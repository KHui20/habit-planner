@file:Suppress("FunctionNaming", "MaxLineLength", "LongMethod")
@file:OptIn(ExperimentalTestApi::class)

package com.kyle.planner.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.QuickAddDraft
import com.kyle.planner.ui.model.RepeatDraft
import com.kyle.planner.ui.model.RepeatKind
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals

private const val MINUTE = 60_000L

private fun Phone.habit(
    title: String,
    date: LocalDate = THU,
    target: String = "",
) = data {
    Commands.quickAdd(
        this,
        QuickAddDraft(title = title, kind = ItemKind.HABIT, repeat = RepeatDraft(RepeatKind.DAILY), target = target),
        date,
    )
}

private fun Phone.task(
    title: String,
    date: LocalDate = THU,
) = data { Commands.quickAdd(this, QuickAddDraft(title = title), date) }

private fun Phone.checkbox(title: String) = ui.onNodeWithTag(RowTags.check(id(title)))

/** Tester (T-020): Script A of the CP1 checkpoint, the steps a headless window can do, on the real screens. */
class TesterScriptAUiTest {
    @Test
    fun a2_a4_to_a8_firstLaunchAddingAndTicking() =
        onPhone {
            // A2: today's date, the first-launch hint, no sign-in
            awaitTag(UiTags.FIRST_HINT)
            awaitText("Add your first habit")
            awaitText("Thursday, December 24, 2026")
            // A4
            quickAdd("Test A")
            awaitText("Checklist")
            checkbox("Test A").assertIsOff()
            // A5
            quickAdd("Stretch", "HABIT", "DAILY", target = "5")
            await(inRow(id("Stretch"), "0/5 min"))
            // A6: Gym only on Monday, Wednesday, Friday
            quickAdd("Gym", "HABIT", "WEEKDAYS", "MONDAY", "WEDNESDAY", "FRIDAY")
            val gym = id("Gym")
            assertFalse(exists(hasTestTag(RowTags.row(gym))), "today is a Thursday")
            val shownOn = mutableListOf<LocalDate>()
            for (offset in 1..7) {
                nextDay()
                awaitText(
                    "December ".takeIf { uiDay(offset).year == 2026 }.orEmpty() +
                        if (uiDay(offset).year == 2026) "${uiDay(offset).day}, 2026" else "",
                )
                await(hasTestTag(RowTags.row(id("Stretch"))))
                if (exists(hasTestTag(RowTags.row(gym)))) shownOn += uiDay(offset)
            }
            assertEquals(listOf(uiDay(1), uiDay(4), uiDay(6)), shownOn)
            tapText("Today")
            // A7
            quickAdd("Test B, with comma")
            quickAdd("Test C")
            for (title in listOf("Test A", "Stretch", "Test B, with comma", "Test C")) {
                awaitText(title)
                assertEquals(
                    1,
                    data {
                        planning.days
                            .day(THU)
                            .lines
                            .count { it.item.title == title }
                    },
                    title,
                )
            }
            // A8
            val tick = RowTags.check(id("Test A"))
            tap(tick)
            ui.waitUntil(
                "ticked",
                10_000,
            ) {
                data {
                    planning.days
                        .day(THU)
                        .lines
                        .first { it.item.title == "Test A" }
                        .status.name
                } == "DONE"
            }
            ui.onNodeWithTag(tick).assertIsOn()
            tap(tick)
            ui.waitUntil("unticked", 10_000) {
                data {
                    planning.days
                        .day(THU)
                        .lines
                        .first { it.item.title == "Test A" }
                        .status.name
                } ==
                    "OPEN"
            }
            ui.onNodeWithTag(tick).assertIsOff()
            tap(tick)
            ui.waitUntil("ticked again", 10_000) {
                data {
                    planning.days
                        .day(THU)
                        .lines
                        .first { it.item.title == "Test A" }
                        .status.name
                } ==
                    "DONE"
            }
            ui.onNodeWithTag(tick).assertIsOn()
        }

    @Test
    fun a9_aDraggedTaskStaysOnTopAfterTheAppIsReopened() =
        onPhone {
            listOf("Test A", "Test B", "Test C").forEach { task(it) }
            awaitText("Test C")
            assertEquals(listOf("Test A", "Test B", "Test C"), rowOrder("Test C", "Test B", "Test A"))
            ui.onNodeWithTag(RowTags.handle(id("Test C")), useUnmergedTree = true).performTouchInput {
                down(center)
                advanceEventTime(800)
                repeat(10) { moveBy(Offset(0f, -30f)) }
                up()
            }
            ui.waitUntil("dragged", 10_000) { rowOrder("Test A", "Test B", "Test C").first() == "Test C" }
            restart()
            awaitText("Test C")
            assertEquals(listOf("Test C", "Test A", "Test B"), rowOrder("Test A", "Test B", "Test C"))
        }

    @Test
    fun a10_subtasksShowOneOfTwoAndNeverTickTheParent() =
        onPhone {
            val b = task("Test B")
            awaitText("Test B")
            tap(RowTags.row(b.id))
            for (part in listOf("part 1", "part 2")) {
                tap(UiTags.ADD_SUBTASK)
                type(UiTags.PROMPT_FIELD, part)
                tap(UiTags.SAVE)
                await(hasText(part))
            }
            tap(RowTags.check(id("part 1")))
            awaitText("Subtasks 1/2")
            tap(UiTags.BACK)
            await(inRow(b.id, "1/2"))
            checkbox("Test B").assertIsOff()
        }

    @Test
    fun a11_to_a15_timersPauseResumeSurviveAKillAndManualLogging() =
        onPhone {
            habit("Stretch", target = "5")
            task("Test A")
            awaitText("Test A")
            val stretch = id("Stretch")
            val testA = id("Test A")
            // A11
            tap(RowTags.timer(stretch))
            await(inRow(stretch, "Running 0:00"))
            tick(20_000)
            await(inRow(stretch, "Running 0:20"))
            await(hasContentDescription("Stop timer for Stretch"))
            // A12: one timer at a time
            tap(RowTags.timer(testA))
            await(inRow(testA, "Running"))
            awaitGone(inRow(stretch, "Running"))
            await(hasContentDescription("Start timer for Stretch"))
            // A13: 1 min, pause 1 min, 1 min = 2 min
            tick(MINUTE)
            tap(RowTags.timer(testA))
            await(inRow(testA, "1 min"))
            tick(MINUTE)
            tap(RowTags.timer(testA))
            await(inRow(testA, "Running"))
            tick(MINUTE)
            tap(RowTags.timer(testA))
            await(inRow(testA, "2 min"))
            // A14 / A27: the timer keeps counting while the app is closed
            tap(RowTags.timer(stretch))
            await(inRow(stretch, "Running"))
            clock.nowMs += MINUTE
            restart()
            await(inRow(stretch, "Running 1:20"))
            tap(RowTags.timer(stretch))
            awaitGone(inRow(stretch, "Running"))
            // A15
            rowMenu("Stretch", "Log time…")
            type(UiTags.PROMPT_FIELD, "5")
            tap(UiTags.SAVE)
            await(inRow(stretch, "6/5 min"))
            checkbox("Stretch").assertIsOff()
            rowMenu("Stretch", "Log time…")
            type(UiTags.PROMPT_FIELD, "0")
            awaitText("Enter 1 to 1440 minutes")
            ui.onNodeWithTag(UiTags.SAVE).assertIsNotEnabled()
            type(UiTags.PROMPT_FIELD, "1440")
            ui.onNodeWithTag(UiTags.SAVE).assertIsEnabled()
            tapText("Cancel")
        }

    @Test
    fun a16_to_a19_copyItemEditTheCopyCopyDayAndCopyWeek() =
        onPhone {
            val a = task("Test A")
            habit("Stretch")
            data {
                planning.days.setStatus(a.id, THU, com.kyle.planner.domain.OccurrenceStatus.DONE)
                planning.timeLog.logTime(a.id, THU, 7)
            }
            awaitText("Test A")
            // A16: "Copy to…" makes a task of its own, unticked and with no logged time
            rowMenu("Test A", "Copy to…")
            tapText("OK")
            awaitText("Copied to")
            nextDay()
            awaitText("Friday, December 25, 2026")
            await(hasText("Test A"))
            val copy =
                data {
                    planning.days
                        .day(uiDay(1))
                        .lines
                        .single { it.item.title == "Test A" }
                        .item.id
                }
            assertNotEquals(a.id, copy)
            ui.onNodeWithTag(RowTags.check(copy)).assertIsOff()
            assertFalse(exists(inRow(copy, "min")), "no logged time on the copy")
            // A17
            tap(RowTags.row(copy))
            type(UiTags.TITLE_FIELD, "Copy edited")
            tap(UiTags.BACK)
            await(inRow(copy, "Copy edited"))
            awaitText("Tomorrow")
            previousDay()
            await(inRow(a.id, "Test A"))
            ui.onNodeWithTag(RowTags.check(a.id)).assertIsOn()
            // A18
            tap(UiTags.DAY_MENU)
            tapText("Copy day to…")
            pickDate(uiDay(2))
            awaitText("Copied 1 item")
            nextDay()
            nextDay()
            await(hasTestTag(RowTags.row(a.id)))
            ui.onNodeWithTag(RowTags.check(a.id)).assertIsOff()
            assertFalse(exists(inRow(a.id, "min")))
            assertEquals(
                listOf("Stretch", "Test A"),
                data {
                    planning.days
                        .day(uiDay(2))
                        .lines
                        .map { it.item.title }
                        .sorted()
                },
            )
            // A19
            tapText("Today")
            tap(UiTags.DAY_MENU)
            tapText("Copy week to…")
            tapText("OK")
            awaitText("to the week of")
            repeat(7) { nextDay() }
            awaitText("Thursday, December 31, 2026")
            await(hasTestTag(RowTags.row(a.id)))
        }

    @Test
    fun a20_a21_a27_skipMoveToTomorrowAndForceStop() =
        onPhone(keepPrefs = true) {
            val gym =
                data {
                    val days = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)
                    val repeat = RepeatDraft(RepeatKind.WEEKDAYS, weekdays = days)
                    Commands.quickAdd(this, QuickAddDraft(title = "Gym", kind = ItemKind.HABIT, repeat = repeat), THU)
                }
            val stretch = habit("Stretch")
            awaitText("Stretch")
            // A20
            nextDay()
            await(hasTestTag(RowTags.row(stretch.id)))
            rowMenu("Stretch", "Skip")
            await(inRow(stretch.id, "Skipped"))
            nextDay()
            await(hasText("December 26, 2026", substring = true))
            await(hasTestTag(RowTags.row(stretch.id)))
            awaitGone(inRow(stretch.id, "Skipped"))
            // A21: Friday is the next Gym day; move it to Saturday
            previousDay()
            await(hasTestTag(RowTags.row(gym.id)))
            tap(RowTags.tomorrow(gym.id))
            // D25: the "Moved to" line is hidden until "Show moved" is on
            awaitGone(hasTestTag(RowTags.row(gym.id)))
            assertFalse(exists(hasText("Undo move")), "Show moved is off by default")
            toggle(UiTags.SHOW_MOVED)
            await(inRow(gym.id, "Moved to Sat, Dec 26"))
            restart()
            awaitText("Thursday, December 24, 2026")
            nextDay()
            await(inRow(gym.id, "Moved to Sat, Dec 26"))
            await(hasText("Undo move"))
            ui.onNodeWithTag(RowTags.check(gym.id)).assertIsNotEnabled()
            for (tag in listOf(RowTags.timer(gym.id), RowTags.tomorrow(gym.id), RowTags.more(gym.id))) {
                assertFalse(exists(hasTestTag(tag)), "a moved row offers only Undo move: $tag")
            }
            nextDay()
            awaitText("Saturday, December 26, 2026")
            await(hasTestTag(RowTags.check(gym.id)))
            // A27: everything is still there after a force stop
            restart()
            awaitText("Thursday, December 24, 2026")
            await(hasTestTag(RowTags.row(stretch.id)))
            nextDay()
            await(inRow(stretch.id, "Skipped"))
            await(inRow(gym.id, "Moved to Sat, Dec 26"))
        }

    @Test
    fun a22_a23_statsTodayCardStreakAndCalendar() =
        onPhone {
            val stretch = habit("Stretch")
            val a = task("Test A")
            task("Test B")
            task("Test C")
            data {
                planning.days.setStatus(a.id, THU, com.kyle.planner.domain.OccurrenceStatus.DONE)
                planning.days.setStatus(stretch.id, uiDay(1), com.kyle.planner.domain.OccurrenceStatus.SKIPPED)
                planning.timeLog.logTime(stretch.id, THU, 5)
            }
            awaitText("Stretch")
            tap(RowTags.check(stretch.id))
            tap(UiTags.NAV_STATS)
            await(hasTestTag(UiTags.stat("Today")) and hasText("2 of 4 done"))
            awaitText("5 min")
            await(hasTestTag(UiTags.stat("streak_${stretch.id}")))
            await(
                hasText("1 day") and
                    androidx.compose.ui.test
                        .hasAnyAncestor(hasTestTag(UiTags.stat("streak_${stretch.id}"))),
            )
            // A23: today is outlined (and says so), tomorrow's skip is not judged; weeks start on Monday
            await(hasContentDescription("Thu, Dec 24 (today)", substring = true))
            await(hasContentDescription("Fri, Dec 25: —", substring = false))
            val monday = ui.onAllNodes(hasText("Mo")).fetchSemanticsNodes().maxOf { it.positionInRoot.x }
            val sunday = ui.onAllNodes(hasText("Su")).fetchSemanticsNodes().maxOf { it.positionInRoot.x }
            assertEquals(true, monday < sunday, "Monday is the first column")
        }

    @Test
    fun a28_yesterdaysUntickedTaskIsMissedNextMorningAndMovesToToday() =
        onPhone {
            val b = task("Test B")
            awaitText("Test B")
            clock.nowMs += 24 * 60 * MINUTE
            restart()
            awaitText("Missed")
            awaitText("From Yesterday")
            tap(RowTags.missedMove(b.id))
            await(hasTestTag(RowTags.row(b.id)))
            awaitGone(hasText("Missed"))
            previousDay()
            // D25: hidden until "Show moved" is on
            awaitText("Nothing planned")
            assertFalse(exists(hasTestTag(RowTags.row(b.id))), "Show moved is off by default")
            toggle(UiTags.SHOW_MOVED)
            await(inRow(b.id, "Moved to"))
        }

    @Test
    fun a26_theLargestFontStillShowsARunningTimersButtons() =
        onPhone(fontScale = 2f) {
            val item = habit("A habit with a rather long name that has to wrap", target = "30")
            await(hasTestTag(RowTags.timer(item.id)))
            tap(RowTags.timer(item.id))
            await(inRow(item.id, "Running"))
            for (tag in listOf(RowTags.check(item.id), RowTags.timer(item.id), RowTags.tomorrow(item.id), RowTags.more(item.id))) {
                ui.onNodeWithTag(tag).assertIsDisplayed()
                val size = ui.onNodeWithTag(tag).fetchSemanticsNode().size
                // the tick box's own node is the 24 px box; the icon buttons carry their 40+ px touch target
                val least = if (tag == RowTags.check(item.id)) 24 else 40
                assertEquals(true, size.width >= least && size.height >= least, "$tag is cut off: $size")
            }
            for (tag in listOf(UiTags.NAV_TODAY, UiTags.NAV_PLAN, UiTags.NAV_STATS, UiTags.NAV_SETTINGS, UiTags.FAB)) {
                ui.onNodeWithTag(tag).assertIsDisplayed()
            }
        }
}
