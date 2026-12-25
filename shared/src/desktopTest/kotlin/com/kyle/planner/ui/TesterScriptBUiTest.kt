@file:Suppress("FunctionNaming", "MaxLineLength", "LongMethod")
@file:OptIn(ExperimentalTestApi::class)

package com.kyle.planner.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.kyle.planner.data.DatabaseOpenException
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.Project
import com.kyle.planner.sync.Change
import com.kyle.planner.sync.FieldKey
import com.kyle.planner.sync.Hlc
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.QuickAddDraft
import com.kyle.planner.ui.model.RepeatDraft
import com.kyle.planner.ui.model.RepeatKind
import kotlinx.coroutines.flow.first
import kotlinx.datetime.LocalTime
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

private const val HOUR = 3_600_000L

private fun Phone.timed(
    title: String,
    start: String,
    minutes: Int,
) = data { Commands.quickAdd(this, QuickAddDraft(title = title, start = start, minutes = "$minutes"), THU) }

private fun Phone.lectureLunchReview() =
    Triple(timed("Lecture", "09:00", 60), timed("Lunch", "10:00", 30), timed("Review", "10:30", 45)).also { awaitText("Review") }

private fun Phone.times(
    id: String,
    range: String,
) = await(hasTestTag(RowTags.time(id)) and hasText(range), "$id at $range")

private fun Phone.editDuration(
    title: String,
    minutes: Int,
) {
    rowMenu(title, "Edit time…")
    type(UiTags.MINUTES_FIELD, "$minutes")
    tap(UiTags.SAVE)
    awaitGone(hasTestTag(UiTags.MINUTES_FIELD))
}

private fun Phone.targetHabit(
    title: String,
    logged: Int,
): String =
    data {
        val draft = QuickAddDraft(title = title, kind = ItemKind.HABIT, repeat = RepeatDraft(RepeatKind.DAILY), target = "5")
        Commands.quickAdd(this, draft, THU).id.also { planning.timeLog.logTime(it, THU, logged) }
    }

/** The most common colour behind a row's badge text: the badge background. */
private fun Phone.badgeColour(
    itemId: String,
    text: String,
): Color {
    val pixels =
        ui
            .onAllNodes(inRow(itemId, text), useUnmergedTree = true)
            .onFirst()
            .captureToImage()
            .toPixelMap()
    return (0 until pixels.width)
        .flatMap { x -> (0 until pixels.height).map { y -> pixels[x, y] } }
        .groupingBy { it }
        .eachCount()
        .maxBy { it.value }
        .key
}

/** Tester (T-020): Part B of the CP1 checkpoint and the other screen-level rules, on the real screens. */
class TesterScriptBUiTest {
    @Test
    fun b1_to_b4_timeBlocksResizeReorderAndCascadeOff() =
        onPhone {
            // B1, typed into the quick-add sheet
            awaitTag(UiTags.FIRST_HINT)
            quickAdd("Lecture", start = "09:00", minutes = "60")
            quickAdd("Lunch", start = "10:00", minutes = "30")
            quickAdd("Review", start = "10:30", minutes = "45")
            awaitText("Schedule")
            val lecture = id("Lecture")
            val lunch = id("Lunch")
            val review = id("Review")
            times(lecture, "09:00–10:00")
            times(lunch, "10:00–10:30")
            times(review, "10:30–11:15")
            assertEquals(listOf("Lecture", "Lunch", "Review"), rowOrder("Review", "Lunch", "Lecture"))
            // B2
            ui.onNodeWithTag(UiTags.CASCADE).assertIsOn()
            editDuration("Lecture", 90)
            times(lecture, "09:00–10:30")
            times(lunch, "10:30–11:00")
            times(review, "11:00–11:45")
            // B3: drag Review above Lunch
            ui.onNodeWithTag(RowTags.handle(review), useUnmergedTree = true).performTouchInput {
                down(center)
                advanceEventTime(800)
                repeat(10) { moveBy(Offset(0f, -8f)) }
                up()
            }
            times(review, "10:30–11:15")
            times(lunch, "11:15–11:45")
            assertEquals(listOf("Lecture", "Review", "Lunch"), rowOrder("Lunch", "Review", "Lecture"))
            // B4
            tap(UiTags.CASCADE)
            ui.waitUntil("cascade off", 10_000) { !data { planning.days.day(THU).cascadeTimes } }
            editDuration("Lecture", 60)
            times(lecture, "09:00–10:00")
            times(review, "10:30–11:15")
            times(lunch, "11:15–11:45")
            tap(UiTags.CASCADE)
            ui.waitUntil("cascade on", 10_000) { data { planning.days.day(THU).cascadeTimes } }
        }

    @Test
    fun b8_moveToDateShowsMovedToAndUndoPutsLunchBack() =
        onPhone {
            val (lecture, lunch, review) = lectureLunchReview()
            rowMenu("Lunch", "Move to date…")
            tapText("OK")
            // D25: the "Moved to" line is hidden until "Show moved" is on
            awaitGone(hasTestTag(RowTags.row(lunch.id)))
            assertFalse(exists(hasText("Undo move")), "Show moved is off by default")
            toggle(UiTags.SHOW_MOVED)
            await(inRow(lunch.id, "Moved to Fri, Dec 25"))
            await(hasText("Undo move"))
            tapText("Undo move")
            awaitGone(hasText("Undo move"))
            times(lunch.id, "10:00–10:30")
            times(lecture.id, "09:00–10:00")
            times(review.id, "10:30–11:15")
            nextDay()
            awaitText("Nothing planned")
        }

    @Test
    fun b5_to_b7_planProjectSubtaskBreadcrumbAndAddToDate() =
        onPhone {
            // B5
            tap(UiTags.NAV_PLAN)
            tapText("New project")
            type(UiTags.PROMPT_FIELD, "Research")
            tap(UiTags.SAVE)
            await(hasText("Research"))
            val project =
                data {
                    planner.projects
                        .observeAll()
                        .first()
                        .single()
                        .id
                }
            tap(UiTags.option("add_task_$project"))
            type(UiTags.TITLE_FIELD, "Draft manuscript")
            click(hasText("High"))
            tap(UiTags.SAVE)
            await(hasText("Draft manuscript"))
            val draft = id("Draft manuscript")
            await(hasText("High") and hasAnyAncestor(hasTestTag(UiTags.node(draft))))
            click(hasContentDescription("More actions for Draft manuscript"))
            tap(UiTags.option("Add subtask…"))
            type(UiTags.PROMPT_FIELD, "Methods section")
            tap(UiTags.SAVE)
            awaitTag(UiTags.toggle(draft))
            assertFalse(exists(hasText("Methods section")), "subtasks are folded until asked for")
            tap(UiTags.toggle(draft))
            await(hasText("Methods section"))
            val methods = id("Methods section")
            // B6
            tap(UiTags.addToday(methods))
            awaitText("added to today")
            tap(UiTags.NAV_TODAY)
            await(hasTestTag(RowTags.row(methods)))
            await(inRow(methods, "Research › Draft manuscript"))
            tap(RowTags.row(methods))
            await(hasText("Research"))
            await(hasTestTag(UiTags.crumb(draft)))
            tap(UiTags.crumb(draft))
            await(hasTestTag(UiTags.ADD_SUBTASK))
            await(hasText("Methods section") and hasAnyAncestor(hasTestTag(RowTags.check(methods))).not())
            tap(UiTags.BACK)
            await(hasTestTag(UiTags.crumb(draft)))
            tap(UiTags.BACK)
            await(hasTestTag(RowTags.row(methods)))
            // B7
            tap(UiTags.NAV_PLAN)
            click(hasContentDescription("More actions for Draft manuscript"))
            tap(UiTags.option("Add to date…"))
            pickDate(uiDay(6))
            awaitText("Added to")
            ui.waitUntil("planned next week", 10_000) {
                data {
                    planning.days
                        .day(uiDay(6))
                        .lines
                        .any { it.item.id == draft }
                }
            }
            // it has a day now, so it has left the unscheduled list
            awaitGone(hasTestTag(UiTags.node(draft)))
            tap(UiTags.NAV_TODAY)
            repeat(6) { nextDay() }
            await(hasTestTag(RowTags.row(draft)))
        }

    @Test
    fun b9_dayStartAtTwoKeepsOneInTheMorningOnYesterday() =
        onPhone {
            awaitTag(UiTags.FIRST_HINT)
            clock.nowMs = UI_NOW - 9 * HOUR // Thursday 01:00
            restart()
            awaitText("Thursday, December 24, 2026")
            tap(UiTags.NAV_SETTINGS)
            tap(UiTags.DAY_START)
            // the list of half hours is lazy: scroll until 02:00 exists
            await(hasTestTag(UiTags.option("00:00")))
            click(hasTestTag(UiTags.option("02:00")))
            await(hasText("02:00"))
            tap(UiTags.NAV_TODAY)
            awaitText("Wednesday, December 23, 2026")
            assertEquals(LocalTime(2, 0), data { planner.settings.get().dayStart })
        }

    @Test
    fun section2_deletingATaskAsksWithTheSubtaskCountAndRemovesThemAll() =
        onPhone {
            val parent = data { Commands.quickAdd(this, QuickAddDraft(title = "Parent"), THU) }
            val child = data { Commands.addSubtask(this, parent, "Child one") }
            data {
                Commands.addSubtask(this, child, "Grandchild")
            }
            awaitText("Parent")
            tap(RowTags.row(parent.id))
            tap(UiTags.DETAIL_MENU)
            tap(UiTags.option("Delete…"))
            awaitText("Its 2 subtasks are deleted too")
            tapText("Cancel")
            assertNotNull(data { planner.items.get(child.id) })
            tap(UiTags.DETAIL_MENU)
            tap(UiTags.option("Delete…"))
            tapText("Delete")
            // the page leaves by itself and nothing is left
            awaitTag(UiTags.FIRST_HINT)
            assertNull(data { planner.items.get(child.id) })
        }

    @Test
    fun section3_reachingTheTargetHighlightsTheBadgeAndDoesNotTick() =
        onPhone {
            val short = targetHabit("Short", logged = 4)
            val met = targetHabit("Met", logged = 5)
            await(inRow(short, "4/5 min"))
            await(inRow(met, "5/5 min"))
            assertNotEquals(badgeColour(short, "4/5 min"), badgeColour(met, "5/5 min"))
            ui.onNodeWithTag(RowTags.check(met)).assertIsOff()
        }

    @Test
    fun section7_theProjectPartOfTheBreadcrumbOpensItsPage() =
        onPhone {
            val item =
                data {
                    planner.projects.create(Project("research", "Research", sortKey = "m"))
                    planner.items.create(Item("paper", ItemKind.TASK, "Paper", projectId = "research", sortKey = "m"))
                    planning.backlog.addToDay("paper", THU)
                    "paper"
                }
            await(hasTestTag(RowTags.row(item)))
            tap(RowTags.row(item))
            await(hasTestTag(UiTags.BACK))
            // the page's content arrives after its Back arrow
            await(hasText("Research"))
            ui.onNode(hasText("Research")).assertHasClickAction()
            // D43 (closes T-020 finding F-1): it opens Plan at that project
            tap(UiTags.crumb("research"))
            await(hasTestTag(UiTags.projectHandle("research")))
        }

    @Test
    fun section7_backFromAnItemReturnsToTheDayItWasOpenedFrom() =
        onPhone {
            val item = data { Commands.quickAdd(this, QuickAddDraft(title = "Later"), uiDay(3)) }
            repeat(3) { nextDay() }
            await(hasTestTag(RowTags.row(item.id)))
            tap(RowTags.row(item.id))
            awaitTag(UiTags.BACK)
            tap(UiTags.BACK)
            await(hasTestTag(RowTags.row(item.id)))
            awaitText("Sunday, December 27, 2026")
        }

    @Test
    fun section9_aClockFarAheadShowsTheWarningInSettings() =
        onPhone {
            tap(UiTags.NAV_SETTINGS)
            awaitTag(UiTags.VERSION)
            assertFalse(exists(hasText("clock looks wrong", substring = true)))
            data {
                planner.writer.applyRemote(
                    listOf(Change("c", "x", Hlc(clock.nowMs + 23 * HOUR, 0, "x"), FieldKey("project", "p", "name"), JsonPrimitive("n"))),
                )
            }
            // the accepted change pushed our clock 23 h ahead; turning the phone's clock back 2 h makes that more than a day
            clock.nowMs -= 2 * HOUR
            tap(UiTags.NAV_TODAY)
            tap(UiTags.NAV_SETTINGS)
            awaitText("clock looks wrong")
        }

    @Test
    fun section10_aDatabaseThatCannotBeOpenedShowsAMessageInsteadOfCrashing() =
        runDesktopComposeUiTest(width = 420, height = 900) {
            setContent { App(darkTheme = false) { throw DatabaseOpenException("Upgrading failed; the backup was put back.") } }
            waitUntil("error screen", 10_000) { onAllNodes(hasTestTag(UiTags.OPEN_FAILED)).fetchSemanticsNodes().isNotEmpty() }
            onNode(hasText("Upgrading failed; the backup was put back.")).assertExists()
            onNode(hasText("Planner could not open its data")).assertExists()
            assertEquals(0, onAllNodes(hasTestTag(UiTags.FAB)).fetchSemanticsNodes().size)
        }

    @Test
    fun section10_theDatabaseIsOpenedOffTheUiThread() =
        runDesktopComposeUiTest(width = 420, height = 900) {
            var uiThread: Thread? = null
            var openedOn: Thread? = null
            setContent {
                uiThread = Thread.currentThread()
                App(darkTheme = false) {
                    openedOn = Thread.currentThread()
                    throw DatabaseOpenException("stop here")
                }
            }
            waitUntil("opened", 10_000) { onAllNodes(hasTestTag(UiTags.OPEN_FAILED)).fetchSemanticsNodes().isNotEmpty() }
            assertNotNull(openedOn)
            assertNotEquals(uiThread, openedOn)
        }

    @Test
    fun section3_aRunningTimerStopsWhenTheLineMovesFromTheScreen() =
        onPhone {
            val item = data { Commands.quickAdd(this, QuickAddDraft(title = "Busy"), THU) }
            awaitText("Busy")
            tap(RowTags.timer(item.id))
            await(inRow(item.id, "Running"))
            tick(90_000)
            tap(RowTags.tomorrow(item.id))
            // D25: the "Moved to" line is hidden until "Show moved" is on
            awaitGone(hasTestTag(RowTags.row(item.id)))
            toggle(UiTags.SHOW_MOVED)
            await(inRow(item.id, "Moved to"))
            assertEquals(
                emptyList(),
                data { planner.timeEntries.observeRunning().first() },
            )
            nextDay()
            await(hasTestTag(RowTags.row(item.id)))
            ui.onNodeWithTag(RowTags.check(item.id)).assertIsOff()
        }
}
