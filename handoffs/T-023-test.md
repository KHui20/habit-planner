# T-023 — Test report (round 1)

Verdict: PASS · Gate: green twice at `d074808` (`bash scripts/gate.sh`, all tasks rerun; desktop 643 tests with 4 skipped, Android host 182, 0 failures) · Criteria passed: 4/4 (the phone-only parts are listed below, unverified)

One correction is needed before the phone test goes to Kyle: step 5 is wrong (see "Phone test").

Branch `t-023-reminders`. No production file or script was changed by the Tester.

Tests: `O` = `shared/src/desktopTest/kotlin/com/kyle/planner/planning/TesterReminderOracleTest.kt`,
`Ph` = `.../planning/TesterReminderDeviceTest.kt`, `S` = `.../data/TesterReminderSyncTest.kt`,
`D` = the developer's `RemindersTest` / `ReminderServiceTest` / `ReminderUiTest` / `ExactAlarmAskTest`.

Round 2 (D60, D61) is at the end; its verdict is current.

## Criteria
| Criterion | Test(s) | Result | Notes |
|---|---|---|---|
| Per timed item, off by default, "At start" or N minutes before; nullable column, v3 part 2, same migration rules | S, D, `TesterV3MigrationTest`, `TesterSchemaMigrationTest`, golden tests | pass | See "Data" |
| Android: right instant; exact if permitted, else inexact with a note; re-scheduled after every listed event; cancelled for done, skipped, moved, deleted; Android 13+ asks on first use | O, Ph, D, code review, release dex | pass | Scheduling is tested; the Android calls are review only |
| D58 one-time prompt; D59 unticked line reminds although import marked the task done | D, code review | pass | |
| Acceptance 3: 08:50 for 09:00 minus 10, follows a cascade shift, survives a reboot, cancelled on done, moved, deleted | D `acceptance3…`, Ph | pass | Reboot is simulated (alarms dropped, list kept) |

## Scheduling against independent oracles
The oracles use `java.time` and their own recurrence, day-start and line rules.

- **Pure function** (O): 6000 random worlds (eight zones including Lord Howe, Santiago, Havana, Casablanca; dates around
  clock changes; six day starts; all rule kinds; stored and projected lines; "+1 day"; lead times 0 to 1440), 115,503
  reminders, equal in content and order, the 100 cap included. 3000 cases of set / keep / cancel equal.
  Fixed checks for the skipped hour, the doubled hour and a time exactly at the day start.
- **Simulated phone** (Ph): 60 histories of 70 changes made through the app's services (add, repeat, tick, skip, move,
  Undo move, re-time, resize, reorder, cascade on and off, delete, restore, remove, copy day, day start, zone setting,
  device zone), then time passes, from minutes to seven weeks, with no app opening. After every change the pending
  alarms equal what the raw tables say; 6436 reminders rang, each exactly once and at its instant; none extra.
- Scheduling and ringing over 90 days leave every table byte for byte unchanged.

## Data
- **Migration:** v1 and v2 to v3 with the column, a child process killed at each step, fresh install equals migrated
  columns: green. `golden/v1`, `v2` have no diff; `golden/v3` holds the same rows as `v2` plus NULL in the new columns
  (checked separately by applying `2.sqm` to `golden/v2`: rows identical, `integrity_check` ok). The stored CREATE text
  differs in spaces only, because v3 was written by a fresh create, as in T-017. No v3 build ever reached the phone (D54).
- **`Writer.putChanged`:** clearing logs exactly one row, `…=null`; never-set, unchanged and unrelated edits log no
  reminder row; `externalId`, `doneOverride` and project notes are left alone by other edits (S). Only five fields can
  be absent from `toFields`, and the app only ever nulls the reminder; project notes are saved as "" by the screen.
- **Convergence** (S): 150 seeds, three replicas setting and clearing concurrently, shuffled and repeated delivery: same
  rows and field clocks, latest write wins, over 300 clears.
- Re-import (also of a trashed task) writes no reminder change and keeps it (D50). A purge stub keeps no reminder.
  An out-of-range remote value is read within 0 to 1440; a wrong type is rejected.

## Android (code review and release build; Robolectric is not a project dependency)
- Manifest: both receivers `exported="false"`, explicit alarm intents; boot, package replaced, `TIME_SET`, zone change
  and exact-alarm permission are deliverable to them. Permissions added: the three expected.
- One alarm per line by data URI; extras are not part of identity; set and cancel build the same intent; the top-up has
  its own action; `FLAG_IMMUTABLE`. The set list is saved before alarms are set.
- Receivers open the database only when it is at v3 with no upgrade marker, under the same lock as the app; exceptions
  are swallowed. No log call. Lock screen: private, public version says only "Reminder".
- D58: inside the open app only (never over splash, upgrade or error), recorded only on a choice, so it survives
  rotation; back = "Not now"; a missing settings page is ignored; never on desktop.
- Release APK: `check_release_dex.py` 0 missing; both `onReceive` bodies and the merged manifest are intact. Signer
  SHA-256 `2029dbde…acae74`. `keystore/` and `release-mappings/` have no diff against `main`. versionCode still 2 (T-026).

## Only a phone can show
Both permission prompts and the two settings links; the notification, its icon, sound, lock-screen hiding and tap to
open; exact and inexact timing and Doze; the five broadcasts really arriving; alarms after days unopened under the
maker's battery saving; the prompt under real rotation and back.

## Phone test (in `T-023-dev.md`)
Short, and steps 1 to 4 and 6 are accurate. Two errors:
1. **Step 5 is wrong.** "Starting in 8 minutes, 5 min before" rings 3 minutes after adding it, which is **5** minutes
   before the start, not 3. It also leaves only 3 minutes to restart. Suggested: "Add one starting in 10 minutes,
   '5 min before'. Restart at once and unlock, do not open the app: it rings 5 minutes before the start."
2. The heading says about 5 minutes; the waits add up to about 20.

## Edge cases run
- [x] Midnight, day start and DST boundary
- [x] Week-start setting (not a setting; D5 Monday, reminders do not use weeks)
- [x] Empty day / no reminders
- [x] Copy then edit
- [x] Timer: not involved in reminders
- [x] Tombstoned item reappears? No alarm for any deleted item
- [x] Sync properties: convergent (seeds 0 to 149)

## Tester tests changed (D46: the new column only, nothing removed or loosened)
Each passes in full with the addition; no new failure past the old stop point.

| File (`shared/src/desktopTest/kotlin/com/kyle/planner/`) | Old | New |
|---|---|---|
| `db/TesterSchemaMigrationTest.kt:56` | `item`: `external_id TEXT`, `done_override INTEGER` | plus `reminder_minutes_before INTEGER` |
| `data/TesterV3MigrationTest.kt` `added["item"]` | `external_id`, `done_override` | plus `reminder_minutes_before` |
| `planning/TesterProjectListTest.kt` `V3_COLUMNS["item"]` | `external_id`, `done_override` | plus `reminder_minutes_before` |
| `data/TesterTrashPurgeTest.kt:132` `SCRUBBED_ITEM` | ends at `done_override to null` | plus `reminder_minutes_before to null` |

## Failures
None.

## Notes (not failing)
- `android:allowBackup` restores `device_prefs` to a new phone, so the first-start prompt is not shown there.
- A "1440 min before" notification says "Starts at HH:mm" without saying tomorrow.
- Rotating while the system notification prompt is open loses the "Notifications are off" message (by review).
- `golden/README.md` lists the v3 columns without `reminder_minutes_before`.

## OPEN QUESTIONS (spec ambiguity)
- A times-per-week habit still reminds after the week's quota is met. Should it go quiet?
- A notification already on screen stays after the task is ticked (only pending alarms are cancelled). Is that fine?

## Round 2 (D60, D61)

Verdict: PASS. Criteria passed: 5/5 (phone-only parts unverified). Phone test step 8 in `T-023-dev.md` must be
reworded before anyone follows it (below).

| Criterion | Result | Evidence |
|---|---|---|
| D60: a met weekly quota quiets the rest of that Monday-start week; unticking restores | PASS | oracles and attacks below |
| D61: a shown notification goes when its line is ticked, skipped, moved or deleted, and not otherwise | PASS (Android calls by review only) | attacks below |
| Round 1 criteria still hold | PASS | whole gate, TesterReminder* |

Gate: green twice at `c4e5113` (`bash scripts/gate.sh`; desktop 662 tests with 4 skipped, Android host 185,
0 failures). One earlier run this round stopped on lint findings in the new Tester test file, fixed in that commit.
The two round-1 oracle tests failed as expected before the oracles learned D60.

### Tester tests changed (old -> new)
| File (`planning/`) | Old | New |
|---|---|---|
| `TesterReminderOracleTest` `RemWorld.reminderAt` (used by `upcoming` and `plan`) | no quota | also quiet if the first covering schedule is times-per-week and the Monday-Sunday week has at least n ticked lines |
| `TesterReminderDeviceTest` `RawOracle.reminderAt` | no quota | the same, from raw rows; schedule query now `ORDER BY item_id, start_date, rowid` |
| `TesterReminderDeviceTest` new repeats in the histories | 1 of 3: daily, weekdays, every N days | 1 of 5: those, or times-per-week 1 or 2 (two shares). The random histories therefore differ from round 1 |
| `TesterReminderDeviceTest` notifications | not modelled | what rings goes on screen; after every change it must equal "still an open line on the day screen"; time passing alone removes none |

No assertion or threshold was removed or lowered. New thresholds: quota silenced a line more than 100 times (2188),
removed notifications more than 300 (1231), surviving ones more than 3000. 4200 changes, 8389 rings, exact match.

### Added attacks
- `TesterReminderOracleTest.denselyTickedWeekly...`: 3000 worlds where every item is a weekly-quota habit with many
  ticks, around clock changes and week ends; equal to the oracle.
- `TesterReminderQuietTest` (11 tests). D60: Sunday and Monday edges, last week's ticks, skip and logged time and a
  running timer do not count, other repeats never go quiet, quota raised, lowered and replaced, lines before the day
  start and reminders that fire in the previous week, an alarm that was not yet cancelled shows nothing, an import
  cannot fill the quota of a repeating task (D47). D61: tick, skip, move to tomorrow, calendar drag to another day,
  remove (scheduled and one-off), delete item, parent with subtask and project, repeat removed, Undo move, import tick;
  nothing removed for re-timing, resizing, reminder off, title, default time, day start, zone, timer, copy, another
  line's delete, quota filled or changed, or keys that are not lines.

### By review
`ReminderWork.reschedule` calls `dismissOutdated` after every change (the change flow is not de-duplicated, so ticking
a line that had no row also triggers it), on resume, start and alarm. Notifications are tagged with the line key, id 0;
listing and cancelling use the same pair. `activeNotifications` needs API 23, minSdk is 26. Not run: no emulator.

### Phone test steps added in round 2
- Step 7 is right.
- **Step 8 cannot be followed as written.** A habit's page has no tick box, and a habit just created is not listed on
  earlier days (its repeat starts on the day shown when it was added). The Monday variant ticks the line itself, which
  silences it with or without the quota. Suggested: "Add a habit, '1 time per week', starting in 5 minutes, 'At start'.
  Tap the next-day arrow and tick it there: today's does not ring. (On a Sunday, add the habit while showing
  Saturday, tick it on Saturday, and give it a time today.)"

### Release
Release APK builds; `tools/check_release_dex.py`: 0 required items missing. Signer SHA-1 `DA:2E:ED:...:1E:46`, the same
key as before; `keystore/` and `release-mappings/` have no difference from `main`. Version still 2 / 0.1.1.

### Notes (not failing)
- Removing a repeat so that today's line leaves the day also removes its notification (read as "deleted").
- "Reminders do not use weeks" in the round 1 edge cases no longer holds (D60).

### Open questions
- None.
