# Decision Log

Only Kyle makes decisions. The Orchestrator records them here the same turn they are given.
Format: `D# | date | decision | consequences`.

## Pending
| ID | Question | Proposed default | Status |
|---|---|---|---|
| D2 | Is a Google account on both devices acceptable as the only login? | Yes | assumed, unconfirmed |
| D4 | Allow more than one running timer? | No (one at a time) | assumed; Kyle confirmed CP1 default 3 |
| D6 | Distribution: sideload APK + Windows installer, or store listings later? | Sideload for v1 | assumed, unconfirmed |

## Decided
| ID | Date | Decision | Consequences |
|---|---|---|---|
| D1 | 2026-10-17 | Sync via Google Drive `appDataFolder` | Polling sync (~1–2 min); OAuth `drive.appdata` scope; ADR-001 records it |
| D3 | 2026-10-17 | Unfinished task stays on its date as missed; Today offers "move to today" | No auto-rollover job; stats count missed |
| D5 | 2026-10-17 | Week starts Monday | Copy-week and weekly stats use ISO weeks |
| D7 | 2026-10-17 | Build in Claude's cloud workspace; deliver APK to Kyle; Windows ships as runnable build first | **Superseded by D30** for where code lives and is built |
| D8 | 2026-10-17 | Toolchain Set B: Gradle 9.7.0 wrapper, Kotlin 2.4.21, Compose MP 1.12.2, AGP 9.3.1, compileSdk 37, targetSdk 36, minSdk 26, SQLDelight 2.4.1, Material3 1.12.0-alpha03, coroutines 1.11.0, datetime 0.8.0, serialization 1.11.0, kotest-property 6.2.6, ktlint-gradle 14.2.0, detekt 1.23.8, JDK 21 (bytecode 17) | Recovery (T-019) keeps these exact versions |
| D9 | 2026-10-17 | Occurrence id is deterministic from (itemId, date) | Two offline devices can't duplicate a day's habit |
| D10 | 2026-10-17 | Test-only libs approved: kotest-property, kotlinx-coroutines-test | — |
| D11 | 2026-10-17 | Snooze: one-tap "Tomorrow" button + a "Move to date…" option (date picker) | Occurrence gets a `movedTo` date; original day shows "moved", not missed |
| D12 | 2026-10-17 | Sub-items are ticked manually; parent never auto-completes | Parent shows progress k/n |
| D13 | 2026-10-17 | Stats rules PD-1..PD-16 accepted | The rule text was in the lost docs/test-plan.md; recover from code (behaviour-rules §8) |
| D14 | 2026-10-17 | Setting: configurable day start (e.g. 02:00); everything "today" uses the logical day | All date logic goes through one `LogicalDay` function |
| D15 | 2026-10-17 | Every item can have a time frame; items in a day can be reordered; per-day "Cascade times" toggle shifts downstream timed items | Occurrence has plannedStart/plannedMinutes; cascade is a pure function in shared/ |
| D16 | 2026-10-17 | Master priority list (backlog) plus Projects → tasks → nested subtasks; any task or subtask can be added to a day; tapping a scheduled subtask opens its detail with breadcrumb; project tasks can recur | Project entity, Item.parentId/projectId/priority/dueDate |
| — | 2026-10-17 | Deferred by Kyle: publishing the OAuth app "In production" — revisit when sync works (T-012) | — |
| D17 | 2026-10-18 | T-006 accepted for single-device use; R3-1 and R3-2 are must-fix blockers for T-012 | Their Tester tests are @Ignore'd and re-enabled in T-012 |
| D18 | 2026-10-18 | A subtask created on one device while another deletes its parent survives as a top-level task after sync | Rule for T-012 |
| — | 2026-10-18 → 10-26 | Orchestrator defaults (all in `docs/spec/behaviour-rules.md`): cascade ON for new days; synced time-zone override; >24 h-ahead changes quarantined and re-checked; DST-gap day start shifts by the gap (PD-12); HLC clock warning; delete/move stops a running timer at that instant; delete cascades to subtasks with a count confirm; "+1 day" never wraps; MOVED lines read-only except Undo move; Undo settles pushed lines; move-back = Undo while untouched else refused; copies skip MOVED-away items; Back returns to the originating day; Stats Today card "k of n done" | Kyle confirmed at CP1 (2026-12-17), with D25's change |
| D19 | 2026-12-17 | NEW SCOPE (v0.2): calendar view — List / Calendar switch on Today; month, week, day; add, move and resize tasks and habits on any date (F10) | No schema change; details pending (D19-detail) |
| D20 | 2026-12-17 | NEW SCOPE (v0.2): project import from one fixed-format file (F11), for Kyle's personal use | Re-import never deletes; done-state rule pending (D20-detail) |
| D21 | 2026-12-17 | No live Asana integration for now. Claude converts Asana CSV exports (or reads Asana via its connector) into the import file. Only **open** tasks are imported; Asana sections become projects; Asana task ID becomes `externalId` | `tools/asana_csv_to_planner.py`; default kept: a completed parent with open subtasks is included as done so its subtasks stay grouped |
| D22 | 2026-12-17 | Import format is JSON (`planner-import` v1), not CSV | CSV links subtasks by name only and mangles multi-line notes |
| D23 | 2026-12-17 | Projects can be reordered; each project's task list hides/shows from an arrow (down = shown, left = hidden); projects can be renamed, recoloured and deleted (F12, F13) | Order syncs (`project.sort_key`); hidden/shown is device-only |
| D24 | 2026-12-17 | Every update must leave existing tasks, habits and calendar data untouched | Additive migrations only, DB backup before migrating, golden-database test, permanent signing key, versionCode always increases |
| D25 | 2026-12-17 | Deleted and moved rows hidden by default with "Show deleted" / "Show moved"; deleted rows viewable and restorable for 30 days, then erased automatically. Optimise for small app size and storage | Soft delete of the subtree; purge also drops change-log history once peers have synced |
| D26 | 2026-12-17 | Reminders: timed items notify at start time or N minutes before; per-item, off by default (F7) | Nullable `item.reminder_minutes_before` (schema v3) |
| D27 | 2026-12-17 | Time-log CSV export in v0.2 (F8) | One row per time entry over a date range |
| D28 | 2026-12-17 | Undo/redo on mobile for all edits; session-only history, cleared on close (F14) | In memory, capped at 50 steps |
| D29 | 2026-12-17 | Deleting a project trashes the project with its tasks and subtasks; logged time stays in stats and export | Restored together |
| D30 | 2026-12-17 | Source lost with the cloud workspace: recover it from the 0.1.0 APK; code and signing key live in a private GitHub repo; work continues in Claude Code on Kyle's PC. A fresh install of the recovered build is accepted **this once**; every later update installs over the previous build without touching on-phone data | T-019, T-020, T-021; CLAUDE.md non-negotiables |
| D31 | 2026-12-20 | Work continues in a Claude Code **cloud** session (not Kyle's PC); WIP is pushed to the task branch often, not only at task end. APKs reach Kyle as files in the chat | Supersedes D30's "work continues on Kyle's PC"; D30's repo/key/one-time-install rules stand. Cloud environment allows dl.google.com and downloads.gradle.org |
| D32 | 2026-12-22 | Remote changes that break entity-level rules (priority range, end before start, unknown time zone, parent cycle) keep the 0.1.0 behaviour: applied, then normalised on read | Revisit in T-012 (sync) |
| D33 | 2026-12-22 | Approved desktop-only libraries outside D8/D10: SQLDelight `sqlite-driver` 2.4.1 (pulls `org.xerial:sqlite-jdbc` 3.53.4.0), Compose Desktop Windows x64 runtime, `kotlinx-coroutines-swing` 1.11.0 | Android APK size unaffected; list them in the README |
| D34 | 2026-12-22 | Copy item/day/week keeps the planned start, length and day offset; it drops only status, completion and logged time (0.1.0 behaviour). The rule text "no time copied" (behaviour-rules §6, A16/A18) means no logged time | Update §6 wording in T-026; no code change |
| D35 | 2026-12-22 | Test-only library approved for T-020: Compose UI test (`ui-test-junit4`) | Not shipped in the APK; same class as D10 |
| D36 | 2026-12-22 | Release builds are minified with R8 from 0.1.1 (Orchestrator advised waiting until a device run; Kyle chose to minify now) | T-028 adds keep rules; the unminified debug APK is handed over beside the release APK as a fallback; each release's R8 mapping file is kept in the repo |
| D37 | 2026-12-23 | 0.1.1 passed the T-021 smoke script (10/10) on Kyle's phone. Current stats behaviour (pinned by `TesterStatsTest`) stands as the rule for now; Kyle expects to adjust it later | CP1-R passed; merged to `main`. Stats changes need a new task once specified |
| D38 | 2026-12-23 | Build T-018, then T-017, then T-016 now; T-022 moves to after them | Deleted projects have no in-app restore until T-022; T-016 hides deleted rows but the Show toggles arrive with T-022 |
| D39 | 2026-12-23 | Calendar (D19-detail): items can be added to past dates; UI behaves like a standard calendar app, where tapping a date opens that day | T-016 |
| D40 | 2026-12-23 | Import (D20-detail): the imported file takes priority over local values, including done state | T-017; import still never deletes and never touches times, timers or occurrences |
| D41 | 2026-12-23 | Calendar month view on phones shows item titles as chips (up to three, then +N); tapping a date opens that day | T-016 |
| D42 | 2026-12-23 | T-022 is built after the calendar (order T-018, T-017, T-016, T-022) | Confirms D38 |
| D43 | 2026-12-23 | Tapping the project name in an item's path opens Plan at that project | Added to T-018; closes T-020 finding F-1 |
| D44 | 2026-12-23 | Deleting a project also trashes the habits that belong to it (counted separately in the confirmation) | T-018 as built; restorable with T-022 |
| D45 | 2026-12-23 | Deleting a single task or habit keeps its logged time in Stats, as a project delete does (changes 0.1.x behaviour) | Built with T-022, not part of T-018 |
| D46 | 2026-12-23 | The Tester may update its own tests for schema v3, keeping every check that existing data is unchanged | T-017; Orchestrator reviews the Tester-file diff |
| D47 | 2026-12-23 | Import: the file's done / not-done state also ticks / unticks the days the task is scheduled on (supersedes T-017's "never touches occurrences" for completion only) | History and Stats change accordingly; times, schedules and timers still untouched; the preview shows how many day ticks change |
| D48 | 2026-12-23 | Import: a task or project in the file that is in the trash is restored and updated (the file wins) | Import still never deletes |
| D49 | 2026-12-23 | Store project notes (white paper says they are copied): one more additive column in the unreleased schema v3 | T-017; shown and editable in Edit project |
| D50 | 2026-12-23 | Import: a field absent from the file (notes, due date) keeps the app's value | T-017 as built; the converter omits empty fields |
| D51 | 2026-12-24 | Undo move brings a line back exactly as it was, including its tick; a ticked line moved to another day arrives there unticked | Ticked lines can be moved by menu or calendar drag; resolves the behaviour-rules §5 vs code disagreement in the rules' favour |
| D52 | 2026-12-24 | `scripts/gate.sh` runs `check --rerun-tasks` | A cached `desktopTest` could report a false GATE GREEN with a failing test (T-016 round 2); gate now takes about 9 minutes |
| D53 | 2026-12-25 | A skipped line moved by menu comes back open (not skipped) on Undo move | Current behaviour kept; narrows D51 to ticks |
| D54 | 2026-12-25 | Build all remaining v0.2 features (T-022 to T-025) and release 0.2.0 (T-026); no interim build | Order as on the board, one task at a time |
| D55 | 2026-12-25 | The 30-day purge applies strictly to items already deleted before 0.2.0: anything older than 30 days is erased at first start | Kyle chose this after being told it happens before he can see them; logged time stays in Stats |
| D56 | 2026-12-25 | The purge keeps trusting the device clock (no two-opening safeguard) | A clock set 31-365 days ahead erases recent trash early; accepted |
| D57 | 2026-12-25 | An erased item that has logged time keeps its name, project and type, so Stats and export stay readable | Everything else about it is erased; T-022 rework, affects T-024 |
| D58 | 2026-12-25 | Exact alarms stay a manual switch (`SCHEDULE_EXACT_ALARM`); the app prompts the user on first start to turn it on, with a button to the system setting | No `USE_EXACT_ALARM`; T-023 |
| D59 | 2026-12-25 | Reminders follow the day's own tick: an unticked line still reminds even if an import marked the task done | As built |
| D60 | 2026-12-26 | A times-per-week habit whose weekly quota is met does not remind again that week; unticking one brings reminders back | T-023 |
| D61 | 2026-12-26 | A notification already showing is cleared when its line is ticked, skipped, moved or deleted | T-023 |
| D62 | 2026-12-28 | Time-log export leaves start and end empty for hand-entered (manual) rows | They only record when the entry was typed; date, minutes and the manual flag remain |
| D63 | 2026-12-29 | Timer start/stop stay undoable; undoing a stop resumes the timer and counts the time in between | T-025 |
| D64 | 2026-12-29 | Undo history lasts while the app process/activity lives; Android Back or Home does not clear it | T-025, as built |
| D65 | 2026-12-30 | A hidden list's arrow points right, a shown one points down (replaces "left when hidden") | T-029 (0.2.1) |
| D66 | 2026-12-30 | Undo or redo keeps an item's original deletion date; the 30 days do not restart | T-030 (0.2.1) |
| D67 | 2026-12-30 | Sync will use the hidden app folder in Google Drive (`drive.appdata`) with Google OAuth sign-in; not MongoDB | T-003, T-012; confirms D2 |
| D68 | 2026-12-30 | 0.2.1: a Missed task opens its day in List view; Calendar Day view is a one-column time grid with tick boxes | T-031, T-032 |
| D69 | 2026-12-31 | Deleting a repeating item offers This one / This and following / All in series. This and following removes ticked days too; the first two are restorable for 30 days | T-035 (0.3.0) |
| D70 | 2026-12-31 | Changes to a repeating item ask which days they apply to; pop-up design approved, with an additive schema v4. Ticked days keep their time; no pop-up for one-day actions or whole-item settings | T-036 (0.3.0); criteria on the board |
| D71 | 2026-12-31 | Routines (preset plan applied to a given day) noted as a later feature; scope to be agreed before building | T-039 |
| D72 | 2026-12-31 | Restoring a "This and following" delete fully undoes it, all later days included, even after the item was added back to the chosen day | T-035 (0.3.0) |
| D73 | 2026-12-31 | Projects priority 1-10 with red-to-green colour scale, priority/due-date sorting and a saved view go on the backlog | T-040 |
| D74 | 2026-12-31 | Custom project categories with a header drop-down, keeping "All projects", go on the backlog | T-041 |
