# T-023 — Test report (round 1)

Verdict: PASS · Gate: green twice at `d074808` (`bash scripts/gate.sh`, all tasks rerun; desktop 643 tests with 4 skipped, Android host 182, 0 failures) · Criteria passed: 4/4 (the phone-only parts are listed below, unverified)

One correction is needed before the phone test goes to Kyle: step 5 is wrong (see "Phone test").

Branch `t-023-reminders`. No production file or script was changed by the Tester.

Tests: `O` = `shared/src/desktopTest/kotlin/com/kyle/planner/planning/TesterReminderOracleTest.kt`,
`Ph` = `.../planning/TesterReminderDeviceTest.kt`, `S` = `.../data/TesterReminderSyncTest.kt`,
`D` = the developer's `RemindersTest` / `ReminderServiceTest` / `ReminderUiTest` / `ExactAlarmAskTest`.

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
