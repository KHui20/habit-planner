# T-023 — Dev handoff (round 1, with D58 and D59)

Branch: `t-023-reminders` · Gate: red, only from 12 Tester tests that do not yet expect the new column (below). `check --rerun-tasks
--continue`: every other task passes. Release build and `check_release_dex.py` pass.

Paths: `S/` = `shared/src/commonMain/kotlin/com/kyle/planner/`, `SQL/` = `shared/src/commonMain/sqldelight/com/kyle/planner/db/`,
`A/` = `androidApp/src/main/kotlin/com/kyle/planner/android/`. Tests: `R` = `commonTest .../planning/RemindersTest.kt`,
`RS` = `desktopTest .../planning/ReminderServiceTest.kt`, `RU` = `desktopTest .../ui/ReminderUiTest.kt`.

## Acceptance criteria → implementation

| Criterion | Where (file:line) | Unit test |
|---|---|---|
| Reminder off by default; "At start" or N minutes before (1 to 1440) | `S/domain/Item.kt:26,32,42`; row on the item page `S/ui/ItemDetailSections.kt:68`; dialog `S/ui/ReminderDialog.kt` | RU `aReminderIsOffByDefaultAndCanBeSetChangedAndSwitchedOff` |
| Nullable `item.reminder_minutes_before`, v3 part 2 (version stays 3; v1, v2 golden files untouched; v3 regenerated) | `SQL/2.sqm:6`, `SQL/Item.sq:23` | `GoldenV3MigrationTest`, `SchemaFromApkTest`, `QueriesFromApkTest`, golden-database test |
| Logged and synced like other fields (a cleared value is logged as null); scrubbed in purge stubs; kept by a task copy, not given to a new subtask | `S/data/ItemSpec.kt:22`, `FieldMappers.kt:50`, `RowMappers.kt:44`, `Writer.kt:187`, `SQL/Item.sq:54`, `S/ui/model/Commands.kt:51` | RS `aChangedOrCleared...`, `aStubLeftByThePurge...`, `aCopyOfATask...` |
| Which alarms should exist: one pure function | `S/planning/Reminders.kt:121` (`upcoming`), `:143` (`plan`) | R (all) |
| Logical day, day start, "+1 day" lines, DST | `Reminders.kt:88` | R `timesBeforeTheDayStart...`, `aClockChangeKeepsTheWallClockTime` |
| Projected (unstored) repeat lines; scheduling writes nothing | `Reminders.kt:133`; `S/planning/ReminderService.kt:53` reads only | R `projectedLines...`; RS `schedulingAndItsProjectedLinesWriteNothing` |
| Never fires for done, skipped, moved, removed, deleted, untimed or archived | `Reminders.kt:99-110` | R `offUntimedDone...`; RS `acceptance3...`, `skipRemoveAndATrashedProjectCancel` |
| Never set for the past; a due, maybe undelivered alarm is not cancelled | `Reminders.kt:134,152-161` | R `nothingPast...`, `anAlarmThatIsDue...` |
| Re-scheduled after every edit, cascade, move, import, restore, purge, day-start or time-zone setting | DB observer: `S/planning/PlanningStore.kt:144`, `A/Env.kt:29`, `A/ReminderWork.kt:16` | RS `changesAreAnnounced...`, `theDayStart...`, `anImport...` |
| ... after reboot, app update, time change, time-zone change, exact-alarm permission granted | `A/ReminderReceivers.kt:46-68`, manifest `:29-39`; also `A/MainActivity.kt:19` | RS `acceptance3...` (reboot), `aChangeOfTheDeviceZone...` (logic only; receivers need the phone) |
| Repeating items keep firing with the app unopened | each fired alarm and a daily inexact top-up reschedule 30 days ahead: `ReminderService.kt:68`, `A/ReminderReceivers.kt:15-31`, `A/AndroidAlarms.kt:59` | RS `aRepeatingItem...`, `aFarOneOff...` |
| Alarm limit; stale alarms cancelled | at most 100 (`Reminders.kt:62`); set alarms remembered in SharedPreferences `reminder_alarms` (`A/AndroidAlarms.kt:30-37,53`) | R `onlyTheSoonestAreSet...` |
| Exact alarm if permitted, else inexact with a note in Settings | `A/AndroidAlarms.kt:39-51`; `S/ui/ReminderSection.kt` | RU `settingsSaysWhen...` (fake phone) |
| POST_NOTIFICATIONS on first use (Android 13+), message if denied | `S/ui/DetailDialogs.kt:28-35`, `shared/src/androidMain/.../ui/ReminderPlatform.android.kt:39` | RU `aDeniedPermission...` (fake phone) |
| Channel; tap opens the app; lock screen private; no user content in logs | `A/ReminderNotifications.kt` (no logging anywhere in the new code) | phone only |
| Receivers never migrate; fail quietly if the DB is mid-migration or unreadable | `A/Env.kt:24`, `AndroidDriverFactory.kt:34` (`isCurrent`), `A/ReminderWork.kt:47` | `AndroidDriverFactoryBackupTest.onlyAnUpToDateDatabase...` |
| A fired alarm shows only if it still stands (checked again against the DB) | `ReminderService.kt:76` | RS `aFiredAlarmShows...` |
| Acceptance 3 (08:50 for 09:00 minus 10; cascade; reboot; done, moved, deleted) | as above | RS `acceptance3FiresAtEightFifty...` |
| (D58) One-time prompt on the first start, only on Android and only if exact alarms are not allowed: button to the system setting, "Not now", never again after either | decision `S/ui/model/ExactAlarmAsk.kt:17`; dialog `S/ui/ExactAlarmPrompt.kt:24`, shown from `S/ui/App.kt:155` | `ExactAlarmAskTest`; RU `aPhoneWithoutExactAlarms...`, `openSettingsOpensThem...` |
| (D58) Never when already allowed (that first start records it, so a later withdrawal does not prompt) or on desktop; not over the splash, upgrade or error screen; survives rotation; no crash without the settings page | part of the open app only (`App.kt:155`); seen-state is device-only: `SharedDevicePrefs.kt:40`, `DevicePrefs.kt:18`; `ReminderPlatform.android.kt:83` | RU `aPhoneThatAllowsExactAlarms...`, `theDesktopIsNeverAsked...`, `thePromptIsNotPutOver...` |
| (D59) An unticked line reminds even if an import marked the task done | as built (`Reminders.kt:99-110`) | RS `anImportThatFinishesATask...` (one-off task and repeating days) |
| Manifest components checked under R8 | `android:name` first; `check_release_dex.py` lists `ReminderAlarmReceiver` and `ReminderSystemReceiver` as ok, 0 missing | release build |

Desktop: no notifications; the Reminder row is on the item page, the Settings section is hidden.
No new library. No version change.

## Choices made

- Reminders follow each line as Today shows it. Hiding a project's list on the Plan tab does not silence it.
- In the first-start prompt, "back" counts as "Not now"; a tap beside the dialog does nothing. Leaving the app without
  choosing brings it back next start. The Settings row stays, and POST_NOTIFICATIONS is still asked at first use.
- Only `SCHEDULE_EXACT_ALARM` is declared (the user allows it under "Alarms & reminders"; on Android 14+ a new install
  starts without it, so reminders are inexact until allowed).
- `Writer.putChanged` now writes a cleared optional field to the change log as null (needed to sync "reminder off").

## Files changed

- `SQL/2.sqm`, `SQL/Item.sq`, golden `v3/planner.db` — the column.
- `S/domain/Item.kt`, `S/data/{ItemSpec,FieldMappers,RowMappers,Writer}.kt` — the field.
- `S/planning/{Reminders,ReminderService}.kt` (new), `PlanningStore.kt`, `Planning.kt`.
- `S/ui/{ReminderDialog,ReminderPlatform,ReminderSection}.kt`, `ui/model/ReminderMessages.kt` (new);
  `DetailDialogs, ItemDetailScreen, ItemDetailSections, ScreenModels, SettingsScreen, Tags` — the setting.
- `S/ui/ExactAlarmPrompt.kt`, `ui/model/ExactAlarmAsk.kt` (new); `App.kt`, `ui/model/DevicePrefs.kt`,
  `SharedDevicePrefs.kt`, `FileDevicePrefs.kt` — the first-start prompt.
- `shared/src/{androidMain,desktopMain}/.../ui/ReminderPlatform.*.kt`, `AndroidDriverFactory.kt` (`isCurrent`).
- `A/{AndroidAlarms,ReminderNotifications,ReminderReceivers,ReminderWork}.kt` (new), `Env.kt`, `MainActivity.kt`,
  manifest, `res/drawable/ic_reminder.xml`.
- Developer tests updated for the new column: `SchemaFromApkTest`, `QueriesFromApkTest`, `GoldenV3MigrationTest`.

## Tester tests that now fail (not edited; D46)

All 12 (of 632 in `:shared:desktopTest`; 182 Android host tests pass) come from `item.reminder_minutes_before`. In a
scratch clone, adding only that column to the four files' expectations made all 35 tests in those classes pass.

| File (`shared/src/desktopTest/kotlin/com/kyle/planner/`) | Failing | Expectation to extend |
|---|---|---|
| `db/TesterSchemaMigrationTest.kt:56` | 2 | add `"reminder_minutes_before INTEGER"` to the `item` columns |
| `data/TesterV3MigrationTest.kt:113` | 6 | add `reminder_minutes_before` to `added["item"]` |
| `planning/TesterProjectListTest.kt:65` | 1 | add it to `V3_COLUMNS["item"]` |
| `data/TesterTrashPurgeTest.kt:131` | 3 | add `"reminder_minutes_before" to null` to `SCRUBBED_ITEM` |

## How to run

```
bash scripts/gate.sh
./gradlew :shared:desktopTest --tests '*Reminder*'
./gradlew :androidApp:assembleRelease && python3 tools/check_release_dex.py \
  androidApp/build/outputs/apk/release/androidApp-release.apk androidApp/build/outputs/mapping/release/mapping.txt
```

## Verified only on a phone (no emulator here)

The permission prompt, the notification itself and its icon, lock-screen hiding, tap-to-open, exact and inexact
timing, Doze, the broadcasts (reboot, app update, clock, zone, permission), and the two settings links.

## Phone test (about 20 minutes including waits and one restart)

1. Open the app for the first time after installing over 0.1.1. On Android 14 or newer a "Reminders may be late" box
   appears: tap "Open settings", allow "Alarms & reminders", go back. Close and reopen the app: the box does not return.
   (If no box appears, exact alarms are already allowed.) Settings › Reminders shows "Exact alarms: On".
2. On Today, add a task that starts about 4 minutes from now. Open it, tap Reminder, choose "At start"; allow
   notifications when asked.
3. Lock the phone. At the start time a notification with the title and "Starts now (HH:mm)" appears. Tap it: the app opens.
4. Add another starting in 4 minutes with "At start", then tick it at once: nothing rings.
5. Add one starting in 10 minutes, "5 min before". Restart the phone at once and unlock it, do not open the app: it rings
   5 minutes before the start.
6. Add one starting in 5 minutes with a reminder, then change its time to 10 minutes later: it rings only at the new time.
7. Add one starting in 3 minutes with "At start". Let it ring and do not tap the notification; open the app from its
   icon and tick the task: the notification disappears. (Opening the app alone leaves it there.)
8. Add a habit, "1 time per week", starting in 5 minutes, with "At start". On its page or on an earlier day of this week,
   tick it once (on a Monday: tick today's, then untick it and it rings). With the tick in place nothing rings.

## Known limits / follow-ups

- Force-stopping the app, or withdrawing "Alarms & reminders", drops alarms until the app is opened again.
- Nothing rings between a restart and the first unlock. After an update that changes the database, nothing rings until
  the app has been opened once (receivers do not migrate).
- Inexact alarms can be several minutes late or more; in deep sleep Android also spaces even exact ones about 9 minutes apart.
- A reminder missed while the phone was off is not shown afterwards; one delivered over 12 hours late is dropped.
- A notification cleared because its line was ticked, skipped, moved or deleted is not shown again on untick or Undo.
- A week's quota filled on another day does not clear a notification already showing (its line is not ticked).
- Lines pushed more than 7 days past their own date are not looked at.
- A development database already at v3 (from a T-017 or T-022 build) lacks the new column, because `2.sqm` changed
  inside the unreleased v3. Released data (v2) migrates normally.

## OPEN QUESTIONS

- None. (The two from the first handoff are answered: D58, D59.)

## Round 2 (D60, D61)

Gate: red, only from the 2 Tester oracle tests below (650 desktop tests; 185 Android host tests pass).
`check --continue` shows no other failing task. Release build and `check_release_dex.py` pass (0 missing). The round 1
gate note and Tester table above are history: the Tester has since updated those four files.

| Criterion | Where (file:line) | Unit test |
|---|---|---|
| (D60) Quota met for the Monday-to-Sunday week of the line's date: no reminders for the rest of that week; next week resumes; unticking restores; read-only | in the pure function, `S/planning/Reminders.kt:100,116`, counted with `Stats.doneInWeek`; whole weeks are loaded, `ReminderService.kt:105,131` | R `aMetQuotaSilences...`, `theQuotaWeek...`; RS `aHabitsMetQuota...`, `theQuotaCountsTicksFromBefore...` |
| (D61) A shown notification is removed when its line is ticked, skipped, moved or deleted, and not otherwise | decision `S/planning/Reminders.kt:159` (`outdated`); `ReminderService.kt:81` (`dismissOutdated`), run with every reschedule `A/ReminderWork.kt:46`; on-screen list `A/ReminderNotifications.kt:50` | R `onlyATickedSkippedMovedOrGone...`; RS `aShownNotification...`, `anImportThatTicks...` |

- D60 applies to any item with a times-per-week repeat, as the quota count on Today and Stats does.
- D61 removes for: a tick (by hand, timer or import), skip, "Remove from day", move to another day, and deleting the
  item or its project. It does not remove for a new time, a reminder switched off, or a quota filled elsewhere.
  The system's list of shown notifications is read; nothing extra is stored.
- Only on a phone: that the system lists and cancels the notifications as expected (`activeNotifications`).

### Tester tests that now fail (not edited)

`planning/TesterReminderOracleTest.kt`, 2 tests (`upcomingEqualsTheOracle...`, `planCancelsExactly...`): the oracle's
`RemWorld.reminderAt` has no quota rule, and its random worlds contain times-per-week rules with ticked days. In a
scratch clone, adding the D60 rule to that oracle and to `RawOracle` in `TesterReminderDeviceTest.kt` made all 11
`TesterReminder*` tests pass. `TesterReminderDeviceTest` passes unchanged too (its histories never depend on it).
