# T-016 — Dev handoff (round 1)

Branch: `t-016-calendar` · Gate: green

Today has a List | Calendar switch with Month, Week and Day views. No schema change, no new
dependency, no new stored field, `versionCode`/`versionName` unchanged. Not run on a phone or
emulator.

Paths below: `ui/` = `shared/src/commonMain/kotlin/com/kyle/planner/ui/`,
`planning/` = `shared/src/commonMain/kotlin/com/kyle/planner/planning/`,
`UiT` = `shared/src/desktopTest/kotlin/com/kyle/planner/ui/CalendarUiTest.kt`,
`SvcT` = `shared/src/desktopTest/kotlin/com/kyle/planner/planning/CalendarServiceTest.kt`.

## Acceptance criteria → implementation
| Criterion (white paper, copied) | Where (file:line) | Tests |
|---|---|---|
| 1. Month view over a 42-day span shows correct completion dots and recurring habits against a reference computation. | `planning/CalendarRange.kt:53` (range), `:60` (day), `:83` (past dot = completion, Stats rules), `:91` (today and later = load); `ui/MonthView.kt:61`, `:215` | SvcT `aMonthShowsRecurringItemsAndDotsAsTheReferenceComputationAndStoresNothing`; UiT `theMonthShowsThreeTitlesThenPlusNWithProjectedHabitsAndADotPerDay` |
| 2. Dragging a 30-minute slot at 14:00 in Week view creates one occurrence with plannedStart 14:00 and plannedMinutes 30. | `ui/model/CalendarGrid.kt:64` (dragSlot), `ui/WeekDrag.kt:103`, `ui/WeekView.kt:147`, `ui/CalendarScreen.kt:213` (quick add pre-filled) | UiT `aLongPressDragOfHalfAnHourAtTwoOclockCreatesOneOccurrence`, `aMouseDragDrawsALengthAndATapTakesHalfAnHour` |
| 3. Dragging a block to another day moves it, and Undo restores it; cascade on and off both behave as in Today. | `planning/CalendarService.kt:67`, `:83` (uses `DayService.moveToDate`, `planning/DayEdits.kt:45`); `ui/CalendarScreen.kt:277` (snackbar Undo) | SvcT `withCascadeOnADragToAnotherDayAndTimePushesLinesAndUndoRestoresBothDays`, `withCascadeOffADragOnlyMovesTheLineItself`; UiT `draggingABlockToAnotherDayMovesItAndUndoRestoresIt` |
| 4. A habit dropped on a day that already has its occurrence is refused with a message. | `ui/CalendarScreen.kt:295`, `ui/model/CalendarMessages.kt:8` (refusal itself is the existing D9 rule in `DayEdits.move`) | SvcT `aHabitDroppedOnADayThatHasItIsRefusedAndNothingIsWritten`; UiT `aHabitDroppedOnADayThatHasItIsRefusedWithAMessage` |
| 5. With day start 02:00, an item at 01:00 appears under the previous day. | `planning/CalendarRange.kt:73` (order by logical minute), `ui/WeekModel.kt`, `ui/model/CalendarGrid.kt:58` | SvcT `withDayStartTwoAnItemAtOneIsAtTheEndOfThePreviousDay`; UiT `withDayStartTwoAnItemAtOneIsAtTheBottomOfThePreviousDaysColumn` |
| 6. Dark mode and 2× font stay usable, and tap targets are at least 48 dp. | `ui/MonthView.kt:123`, `ui/WeekView.kt:229`, `:276`, `:306`, `ui/PlanPickDialog.kt:64` | UiT `inDarkModeWithDoubleFontEveryTargetIsAtLeast48` |

## Behaviour bullets and task lines
| Item | Where | Tests |
|---|---|---|
| "+" or long press on a month cell adds to that date; tap opens the day; past dates allowed with no extra step (D39) | `ui/MonthView.kt:124`, `:145` | UiT `aTapOnADayOpensItAndPlusOrALongPressAddsToItAlsoInThePast` |
| Up to three title chips, then "+N" (D41) | `ui/MonthView.kt:136`, `:188` | UiT month test above |
| Habit takes the tapped date as first day, recurrence picker shown | `ui/CalendarScreen.kt:213`, `ui/TodayDialogs.kt:79` | UiT `aHabitTakesTheTappedDateAsItsFirstDay` |
| "From Plan list" (task or subtask into the slot) | `ui/QuickAdd.kt:47`, `ui/PlanPickDialog.kt:27` | UiT `fromPlanListPutsATaskOrSubtaskInTheSlot` |
| Drag to move and to resize (mouse; long press on touch) | `ui/DragListener.kt:30`, `ui/WeekDrag.kt:64`, `:151` | UiT `aMouseDragMovesABlockAndItsBottomEdgeResizesIt`, `anUntimedChipIsDraggedToAnotherDayAndIntoTheGrid` |
| Swiping still scrolls | `ui/DragListener.kt:30` | UiT `onAPhoneASwipeScrollsTheWeekAndOpensNothing` |
| Arrows step day/week, T is today | `ui/CalendarScreen.kt:157` | UiT `arrowsStepByDayAndWeekAndTReturnsToToday` |
| Day view = existing Today timeline for any date | `ui/TodayScreen.kt:103` | UiT add/tap test |
| Range query up to 42 days | `planning/PlanningStore.kt:68`, `:93`, `planning/CalendarService.kt:41` | SvcT `aRangeIsAtMostSixWeeks`, `theObservedRangeFollowsAWrite` |
| Trashed project's items on no calendar view | `planning/CalendarRange.kt:60` | SvcT `theItemsOfATrashedProjectAreOnNoCalendarDay` |
| Opening and browsing writes nothing | reads only | UiT `openingAndBrowsingTheCalendarWritesNothing` (every column of every table) |
| Carried from T-017: skipping a ticked day keeps the imported done state | `planning/DayService.kt:73` | `ImportProjectNotesTest.skippingAndUnskippingADayKeepsWhatTheImportStated` |

## Month load
1500 items, 8000 occurrences, 2000 time entries, 42 days, five loads on this container:
21 to 60 ms across runs (SvcT `aMonthLoadsQuicklyOnADatabaseWithThousandsOfRows` prints them).
Not measured on a phone.

## Small phone width
Week columns are at least 80 dp (more with large font or overlapping items), so about four days
show at 360 dp. The header, all-day row and grid scroll sideways together and the view opens with
the selected day in sight. Holding a dragged block at an edge scrolls
(UiT `onAPhoneABlockHeldAtTheEdgeScrollsToADayThatWasOffScreen`).

## Files changed
- `planning/CalendarRange.kt`, `planning/CalendarService.kt` — new: range model, dots, drop.
- `planning/PlanningStore.kt`, `Stats.kt`, `DayEdits.kt`, `DayService.kt`, `Planning.kt` — range read;
  completion shared with Stats; move-to-date accepts a time frame; carried fix.
- `ui/CalendarScreen.kt`, `MonthView.kt`, `WeekView.kt`, `WeekGrid.kt`, `WeekDrag.kt`, `WeekModel.kt`,
  `DragListener.kt`, `PlanPickDialog.kt`, `CalendarTags.kt`, `ui/model/CalendarGrid.kt`,
  `ui/model/CalendarMessages.kt` — new.
- `ui/TodayScreen.kt`, `TodayDialogs.kt`, `ScreenModels.kt`, `QuickAdd.kt`, `Components.kt`, `App.kt`,
  `ui/model/Dates.kt` — switch, dated quick add, Undo snackbar, titles.
- Tests: `CalendarUiTest.kt` (16), `CalendarServiceTest.kt` (13), `CalendarGridTest.kt` (6), one
  assertion updated in `ImportProjectNotesTest.kt`. No `Tester*` file edited.

## How to run
```
bash scripts/gate.sh
./gradlew :shared:desktopTest --tests '*Calendar*'
./gradlew :desktopApp:run
./gradlew :androidApp:assembleRelease
python3 tools/check_release_dex.py androidApp/build/outputs/apk/release/androidApp-release.apk androidApp/build/outputs/mapping/release/mapping.txt
```
Gate: green. Release build passes; dex check reports 0 required items missing
(`-PsaveReleaseMapping` not passed).

## Addressed from previous test report
- None (round 1).

## Known limits / follow-ups
- A ticked or skipped line is not dragged to another day (message shown). It can still be re-timed or
  resized on its own day, and "Move to date…" in Day view behaves as before.
- Re-timing and resizing on the same day have no Undo (T-025).
- "Moved to …" lines are not drawn in Month and Week; Day view shows them as before until T-022.
- Dragging a timed block onto the all-day row changes only its day; it keeps its time.
- Month chip and view-switch text stops growing at 1.3× font; at 2× the week title is just the
  Monday ("Dec 21") and block times can be cut off (the full time is in the spoken description).
- Times-per-week habits appear on every day; past-day dots follow Stats (they and subtasks do not
  count).
- Test note: on the desktop test scene, a mouse click injected after a finger drag reaches the grid
  under a dialog. A finger tap after a finger drag and a mouse click after a mouse drag both work, so
  `CalendarUiTest.save` uses the click action instead of a pointer.
- Screenshots (phone width, not in the repo):
  `/tmp/claude-0/s/834201870469/scratchpad/shots/` `month`, `week`, `day` `.png` and `-dark-2x.png`.

## OPEN QUESTIONS
- Should a ticked or skipped item be draggable to another day? It is refused for now, because Undo
  move reopens the original line as not done, so the tick would be lost.
- Related, existing behaviour not changed here: behaviour-rules §5 says "Undo move restores the line
  exactly unless it was ticked on the new day", but `planning/DayEdits.kt:85` always reopens it as
  OPEN. So "Move to date…" then Undo on an already-ticked line in Day view loses the tick. Should
  Undo restore the tick (a fix in a separate task), or should moving a ticked line be refused?
