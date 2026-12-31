# T-036 — Dev handoff (round 2)

Branch: `t-035-series-delete` · Gate: **green** (`bash scripts/gate.sh`: 895 desktop tests, 4 skipped, 187 Android host tests, 0 failed; lint and detekt pass).
Release build, dex check (0 missing), signer (`2029dbde…ae74`) and version (0.3.0 / 5) pass.

## Schema v4 (`3.sqm`, additive only)
Ten nullable columns, added by `ALTER TABLE ... ADD COLUMN` and appended at the end of the two `CREATE TABLE`s. No
existing row is rewritten: every new column is NULL after the upgrade. `MigrationGuard` backs the file up as
`planner.db.bak-v3` first.

| Table | Columns | Meaning |
|---|---|---|
| `schedule` (a period of a series) | `title`, `notes`, `default_start_time`, `default_minutes`, `reminder_minutes_before`, `target_minutes` | what the days of this period have instead of the item's value |
| `occurrence` (one day) | `title`, `notes`, `reminder_minutes_before`, `target_minutes` | what this one day has; its time and length were already `planned_start`, `planned_minutes` |

NULL means "as the level above". "None" set on purpose (no start time, no reminder) is `''` for the start time and
`-1` for the numbers.

## How values resolve
Day, then series period, then item. The period is the schedule whose dates contain the day (`planning/Periods.kt`).
The item row always holds the newest values of the series. A change from day D splits the period running over D; the
periods before D keep the old values in the new columns, and the item takes the new one.

Time and length: the day's own `planned_start` / `planned_minutes` if the day has a stored line, else the period's
default, else the item's.

## What reads what
| Reader | Reads |
|---|---|
| Plan list, Stats names, time log export | the item (newest series name) |
| Day list, Calendar, Missed, item page | day, period, item for that date |
| Reminders | the date's reminder and name; an item is looked at if it, a period or a day has a reminder |
| Timer target | the date's value |
| Streaks and completion | stored ticks and each period's repeat rule, as before |
| Import | writes the item; when it changes a name or notes, that field is cleared on every period and day (D40). A file that states the current value changes nothing |
| Copy day / Copy week | the line's time and length; name, notes, reminder and target are those of the target date |
| Copy to... (a new task) | what the source day shows |
| Move to another date | the line takes its own one-day name, notes, reminder and target along |

## Acceptance criteria → implementation
Paths are under `shared/src/commonMain/kotlin/com/kyle/planner/`. Tests: `E` = SeriesEditServiceTest, `U` =
SeriesChangeUiTest, `M` = GoldenV4MigrationTest.

| Criterion | Where | Unit test |
|---|---|---|
| Time/length (row menu, drag, resize, item page), name, notes, reminder, target ask; "This one" preselected; Cancel writes nothing | ui/TodayDialogs.kt, ui/SeriesDrags.kt, ui/AskField.kt, ui/DetailChanges.kt, ui/SeriesQuestions.kt | U (all but changingRepeat...) |
| Repeat asks This and following or All | ui/SeriesQuestions.kt `askRule`, planning/SeriesEditService.kt `setRule`, planning/SeriesEdits.kt | U.changingRepeat..., E.aNewRepeat..., E.onceFromADay... |
| No pop-up for one-day actions and whole-item settings; cascade stays on its day | unchanged paths; planning/SeriesEditService.kt `change` | E.aNewStartTimeCascades..., U.anUnchangedTime... |
| This one / This and following / All; ticked days keep time and length | planning/SeriesEdits.kt `change` | E.thisOne..., E.thisAndFollowing..., E.allChanges..., E.aTickedDay... |
| Plan, Stats, export show the newest name; This one never changes it; import is for the series | planning/Periods.kt, importing/ImportService.kt | E.theListShows..., E.anImportSpeaks... |
| Name and notes ask once when left; one Undo per change | ui/AskField.kt, ui/UndoRedo.kt; one `writer.write` per change | U.aNameIsAsked..., U.leavingThePage..., E.thisOne... |
| Items without Repeat never ask | `seriesTarget`, `DayLine.repeats`, `CalendarLine.repeats` | U.anUnchangedTime..., E.itemsWithoutARepeat... |
| v4 adds only; backup; golden tests from every version | db/3.sqm | M, GoldenV3MigrationTest, SchemaFromApkTest, TesterGoldenDatabaseTest |

Golden databases: `v3-data` (written by the v3 code before the migration existed, with data in every v3 column) and
`v4` (from the README command).

## Choices the criteria do not settle
- A ticked day asked about with "This and following" or "All" keeps its time and length. Name, notes, reminder and
  target do change on ticked days.
- "This and following" and "All" also replace what single days had of their own, for the changed field only.
- The item page of a repeating item shows the values of the day it was opened for (today when opened from Plan),
  including that day's time if it has an unticked line. "This one" is left out if that day has no line.
- A new Repeat removes unticked and skipped stored lines on days the new rule no longer has; ticked days stay.
  "This and following" is preselected.
- Dragging in the list asks only when the dragged line's start time changes; a plain reorder does not.
- While a question is open, Undo and Redo do nothing. Pressing Undo with unsaved name or notes asks first.
- After a repeat has ended, or once the item is set to "Once", edits work as before; past days keep what was set on
  their periods.

## How to run
```
bash scripts/gate.sh
./gradlew :desktopApp:run
./gradlew :androidApp:assembleRelease
```

## Phone steps (0.3.0 over 0.2.1)
Install over the old app, do not uninstall. First check your items, ticks and reminders are unchanged.
1. Add a task "Test walk", Repeat: Daily, time 09:00. Tick yesterday's or today's line on another test item if you
   want to see that ticked days keep their time.
2. Today, ⋮ on "Test walk", "Edit time…", 07:00, Save. "Change start time" appears with "This one" selected. Press
   Apply: only today moved.
3. Undo: today is 09:00 again.
4. Edit time again, choose "This and following". Yesterday stays 09:00, today and tomorrow are 07:00.
5. Calendar, Day view: drag the block to another time, press Cancel. It goes back.
6. Open the item, change the name, then press Back. "Change name" appears; choose "This and following". Earlier days
   keep the old name; Plan shows the new one.
7. Set the reminder to 5 minutes before, "This one". Only today reminds.
8. Change Repeat: only "This and following" and "All in series" are offered.
9. An item without Repeat: change its time and name. No question appears.
10. On a repeating item's page, type notes and turn the phone before leaving the field: the text is still there. Press
    Back: the question appears. Turn the phone again: it is still there. Cancel.
11. Type a new name, press Done, press Home, open other apps, come back: the question is still waiting.
12. Type notes, then swipe the app away without answering: the old notes are there.
13. Before installing, note some ticked days and the Stats totals; after installing, they are the same.

## Addressed from previous test report
5. **Typed name or notes lost on rotation.** Two causes: the waiting question lived only in memory, and the field's
   saved state was the same object the leaving screen still changed. The question is now saved with the screen's state
   (ui/TypedText.kt `rememberUiActions`) and the field saves copies (ui/AskField.kt). Both go through Android's saved
   instance state, so they also survive Android ending the app in the background. Nothing is written to the database
   before the question is answered. Test: `SeriesChangeUiTest.aQuestionThatOutlivedTheScreen...` and the Tester's
   rotation tests.

## Known limits / follow-ups
- A typed name or notes on a repeating item is not saved until the question is answered. Swiping the app away (or
  restarting the phone) still discards it; nothing stored changes.
- After a rotation the pop-up is back with "This one" selected again.
- The other pop-ups (time, reminder, timer target, repeat) still close on rotation; nothing is changed by that.
- A repeating item's page shows a cascaded start as that day's time.
- `TesterCalendarUiTest.fromPlanListUsesTheDate...` failed once in one of my full runs ("dayFab opened no quick add"),
  then passed three times alone and in the final run. It looks timing-dependent.

## OPEN QUESTIONS
- A ticked day keeps its old time when you change "This and following" or "All" from that very day. Is that right?
