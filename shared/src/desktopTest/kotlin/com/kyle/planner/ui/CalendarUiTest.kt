@file:OptIn(ExperimentalTestApi::class)

package com.kyle.planner.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import app.cash.sqldelight.db.QueryResult
import com.kyle.planner.data.JvmDriverFactory
import com.kyle.planner.data.Planner
import com.kyle.planner.data.TestClock
import com.kyle.planner.data.TestPlanner
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.Schedule
import com.kyle.planner.domain.Settings
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.Dates
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val WAIT_MS = 15_000L
private const val LONG_PRESS_MS = 1_000L

/** Pixels per minute of the week grid at density 1 (an hour is 96 dp). */
private const val MINUTE = 1.6f

/** Big enough for the whole grid: seven columns and 24 hours without scrolling. */
private const val WIDE = 900
private const val TALL = 2_800

/** 2026-12-24 is a Thursday: its week is Mon 21 to Sun 27. */
private val TODAY = LocalDate(2026, 12, 24)

private fun day(offset: Int) = TODAY.plus(offset, DateTimeUnit.DAY)

/** The real [App] on a database file, at density 1 so that pixels are dp. */
private class CalendarPhone(
    val ui: ComposeUiTest,
    fontScale: Float,
    dark: Boolean,
) {
    private val ids = AtomicInteger()
    private val driver = JvmDriverFactory(Files.createTempDirectory("calendar-ui").resolve("planner.db")).create()
    val env =
        AppEnv(
            Planner(driver, TestClock(TestPlanner.START_MS), { TimeZone.UTC }, ids = { "c-${ids.incrementAndGet()}" }),
            { TimeZone.UTC },
        )

    init {
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) { App(darkTheme = dark) { env } }
        }
    }

    fun close() = driver.close()

    fun <T> data(block: suspend AppEnv.() -> T): T = runBlocking { env.block() }

    /** Every column of every row of every table, so that an update in place is seen too. */
    fun rows(): Map<String, String> =
        select("SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name").associateWith { table ->
            val row =
                select("SELECT name FROM pragma_table_info('$table')")
                    .joinToString(" || ',' || ") { "quote(\"$it\")" }
            select("SELECT $row FROM \"$table\" ORDER BY rowid").joinToString("\n")
        }

    private fun select(sql: String): List<String> =
        driver
            .executeQuery(null, sql, { cursor ->
                val found = mutableListOf<String>()
                while (cursor.next().value) found += cursor.getString(0).orEmpty()
                QueryResult.Value(found.toList())
            }, 0)
            .value

    fun task(
        id: String,
        date: LocalDate?,
        start: LocalTime? = null,
        minutes: Int? = null,
        title: String = id,
    ) = data {
        planner.items.create(Item(id, ItemKind.TASK, title, sortKey = id))
        if (date != null) planning.backlog.addToDay(id, date, start, minutes)
    }

    fun habit(
        id: String,
        from: LocalDate,
        start: LocalTime? = null,
        minutes: Int? = null,
    ) = data {
        planner.items.create(Item(id, ItemKind.HABIT, id, defaultStartTime = start, defaultMinutes = minutes, sortKey = id))
        planner.schedules.create(Schedule("s-$id", id, Recurrence.Daily, from))
    }

    fun line(
        id: String,
        date: LocalDate,
    ): Occurrence? =
        data {
            planning.days
                .day(date)
                .lines
                .firstOrNull { it.item.id == id }
                ?.occurrence
        }

    // ---------------- looking ----------------

    fun count(matcher: SemanticsMatcher) = ui.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().size

    fun await(matcher: SemanticsMatcher) = ui.waitUntil("shown: ${matcher.description}", WAIT_MS) { count(matcher) > 0 }

    fun awaitTag(tag: String) = await(hasTestTag(tag))

    fun awaitGone(matcher: SemanticsMatcher) = ui.waitUntil("gone: ${matcher.description}", WAIT_MS) { count(matcher) == 0 }

    fun until(
        what: String,
        condition: () -> Boolean,
    ) = ui.waitUntil(what, WAIT_MS) { condition() }

    fun within(
        tag: String,
        text: String,
    ) = hasText(text, substring = true) and hasAnyAncestor(hasTestTag(tag))

    fun bounds(tag: String) = ui.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    /** Where the node really is, also when scrolled partly out of sight. */
    fun position(tag: String) = ui.onNodeWithTag(tag).fetchSemanticsNode().positionInRoot

    fun text(tag: String): String =
        ui
            .onNodeWithTag(tag)
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.EditableText)
            ?.text
            .orEmpty()

    // ---------------- touching ----------------

    fun tap(tag: String) {
        awaitTag(tag)
        val node = ui.onNodeWithTag(tag)
        runCatching { node.performScrollTo() }
        node.performClick()
        ui.waitForIdle()
    }

    fun calendar(view: CalendarView) {
        tap(CalendarTags.MODE_CALENDAR)
        tap(CalendarTags.calendarView(view.name))
    }

    fun week(vararg awaited: String) {
        calendar(CalendarView.WEEK)
        awaitTag(CalendarTags.WEEK_GRID)
        awaited.forEach { awaitTag(it) }
        ui.waitForIdle()
    }

    /** The point of the week grid at [hour]:[minute] in the column of [date], for a day that starts at midnight. */
    fun at(
        date: LocalDate,
        hour: Int,
        minute: Int = 0,
    ): Offset {
        val x = bounds(CalendarTags.weekHeader(date)).center.x - bounds(CalendarTags.WEEK_GRID).left
        return Offset(x, (hour * 60 + minute) * MINUTE)
    }

    /** Long press at [from] on the grid and drag to [to]. */
    fun touchDrag(
        from: Offset,
        to: Offset,
    ) {
        ui.onNodeWithTag(CalendarTags.WEEK_GRID).performTouchInput {
            down(from)
            advanceEventTime(LONG_PRESS_MS)
            move()
            for (i in 1..8) moveTo(from + (to - from) * (i / 8f))
            up()
        }
        ui.waitForIdle()
    }

    fun mouseDrag(
        from: Offset,
        to: Offset,
    ) {
        ui.onNodeWithTag(CalendarTags.WEEK_GRID).performMouseInput {
            moveTo(from)
            press()
            for (i in 1..8) moveTo(from + (to - from) * (i / 8f))
            release()
        }
        ui.waitForIdle()
    }

    fun tapGrid(point: Offset) {
        ui.onNodeWithTag(CalendarTags.WEEK_GRID).performTouchInput { click(point) }
        ui.waitForIdle()
    }

    /** What Android does on ACTION_CANCEL; the test scope's own `cancel()` does nothing on desktop. */
    @OptIn(InternalComposeUiApi::class)
    fun systemCancel() {
        ui.runOnUiThread { (ui as SkikoComposeUiTest).scene.cancelPointerInput() }
        ui.waitForIdle()
    }

    fun save(title: String) {
        awaitTag(UiTags.TITLE_FIELD)
        ui.onNodeWithTag(UiTags.TITLE_FIELD).performTextInput(title)
        // the semantics action, not a pointer: the test scene mixes up a mouse click after a finger drag
        ui.onNodeWithTag(UiTags.SAVE).performSemanticsAction(SemanticsActions.OnClick)
        awaitGone(hasTestTag(UiTags.TITLE_FIELD))
    }

    fun items() = data { planner.items.observeAll().first() }
}

private fun calendarTest(
    width: Int = 420,
    height: Int = 900,
    fontScale: Float = 1f,
    dark: Boolean = false,
    body: CalendarPhone.() -> Unit,
) = runDesktopComposeUiTest(width = width, height = height) {
    val phone = CalendarPhone(this, fontScale, dark)
    try {
        phone.body()
    } finally {
        phone.close()
    }
}

/** T-016 on the real screens. */
class CalendarUiTest {
    @Test
    fun openingAndBrowsingTheCalendarWritesNothing() =
        calendarTest {
            habit("run", day(-10), LocalTime(7, 0), 30)
            task("rent", TODAY, LocalTime(9, 0), 60)
            val before = rows()

            calendar(CalendarView.MONTH)
            awaitTag(CalendarTags.monthCell(TODAY))
            tap(CalendarTags.CAL_NEXT)
            awaitTag(CalendarTags.monthCell(LocalDate(2027, 1, 31)))
            tap(CalendarTags.CAL_PREV)
            tap(CalendarTags.CAL_PREV)
            tap(CalendarTags.CAL_TODAY)
            tap(CalendarTags.monthCell(day(-3)))
            await(hasTestTag(CalendarTags.block("run", day(-3))))
            tap(CalendarTags.calendarView(CalendarView.MONTH.name))
            tap(CalendarTags.monthCell(day(1)))
            await(hasTestTag(UiTags.DAY_TITLE) and hasText("Tomorrow"))
            tap(CalendarTags.calendarView(CalendarView.WEEK.name))
            awaitTag(CalendarTags.block("run", day(1)))
            tap(CalendarTags.CAL_NEXT)
            awaitTag(CalendarTags.block("run", day(8)))
            tap(CalendarTags.MODE_LIST)
            await(hasTestTag(RowTags.row("rent")))

            assertEquals(before, rows())
        }

    @Test
    fun theMonthShowsThreeTitlesThenPlusNWithProjectedHabitsAndADotPerDay() =
        calendarTest {
            habit("run", day(-10))
            listOf("alpha", "beta", "gamma", "delta").forEachIndexed { i, title -> task("t$i", TODAY, title = title) }
            calendar(CalendarView.MONTH)

            val today = CalendarTags.monthCell(TODAY)
            await(within(today, "+2"))
            // the habit, then the tasks in the order they were put on the day
            listOf("run", "alpha", "beta").forEach { assertEquals(1, count(within(today, it)), it) }
            listOf("gamma", "delta").forEach { assertEquals(0, count(within(today, it)), it) }
            // a habit that is not stored anywhere yet
            assertEquals(1, count(within(CalendarTags.monthCell(day(5)), "run")))
            assertNull(data { planner.occurrences.get("run", day(5)) })

            val described = { date: LocalDate ->
                ui
                    .onNodeWithTag(CalendarTags.monthCell(date))
                    .fetchSemanticsNode()
                    .config
                    .getOrNull(SemanticsProperties.ContentDescription)
                    ?.firstOrNull()
                    .orEmpty()
            }
            assertTrue(described(day(-1)).endsWith("1 item, 0 of 1 done"), described(day(-1)))
            assertTrue(described(TODAY).endsWith("5 items"), described(TODAY))
        }

    @Test
    fun aTapOnADayOpensItAndPlusOrALongPressAddsToItAlsoInThePast() =
        calendarTest {
            calendar(CalendarView.MONTH)

            tap(CalendarTags.monthAdd(day(-10)))
            save("Old thing")
            await(within(CalendarTags.monthCell(day(-10)), "Old"))

            ui.onNodeWithTag(CalendarTags.monthCell(day(-9))).performTouchInput {
                down(center)
                advanceEventTime(LONG_PRESS_MS)
                up()
            }
            ui.waitForIdle()
            save("Older thing")
            await(within(CalendarTags.monthCell(day(-9)), "Older"))

            val ids = items().associate { it.title to it.id }
            assertEquals(OccurrenceStatus.OPEN, line(ids.getValue("Old thing"), day(-10))?.status)
            assertEquals(OccurrenceStatus.OPEN, line(ids.getValue("Older thing"), day(-9))?.status)

            tap(CalendarTags.monthCell(day(-10)))
            await(hasTestTag(CalendarTags.allDayChip(ids.getValue("Old thing"), day(-10))))
        }

    @Test
    fun aLongPressDragOfHalfAnHourAtTwoOclockCreatesOneOccurrence() =
        calendarTest(WIDE, TALL) {
            week()

            touchDrag(at(TODAY, 14) + Offset(0f, 2f), at(TODAY, 14, 30) - Offset(0f, 2f))

            awaitTag(UiTags.START_FIELD)
            assertEquals("14:00", text(UiTags.START_FIELD))
            assertEquals("30", text(UiTags.MINUTES_FIELD))
            save("Dentist")
            val id = items().single().id
            val occurrences = data { planner.occurrences.observeForItem(id).first() }
            assertEquals(1, occurrences.size)
            assertEquals(TODAY, occurrences.single().date)
            assertEquals(LocalTime(14, 0), occurrences.single().plannedStart)
            assertEquals(30, occurrences.single().plannedMinutes)
            awaitTag(CalendarTags.block(id, TODAY))
        }

    @Test
    fun aTapOnAMissedTaskShowsItsDayWhereItCanBeTicked() =
        calendarTest {
            task("late", day(-3))
            awaitTag(RowTags.missed("late"))

            tap(RowTags.missed("late"))
            await(hasTestTag(UiTags.DAY_TITLE) and hasText(Dates.dayTitle(day(-3), TODAY)))
            tap(RowTags.check("late"))
            until("ticked on its own day") { line("late", day(-3))?.status == OccurrenceStatus.DONE }

            // back on today it is missed no longer; Back itself is Android's, and a no-op on the desktop
            ui.onNode(hasText("Today") and !hasTestTag(UiTags.NAV_TODAY)).performClick()
            await(hasTestTag(UiTags.DAY_TITLE) and hasText("Today"))
            awaitGone(hasTestTag(RowTags.missed("late")))
        }

    @Test
    fun moveToTodayOnAMissedRowStillMovesTheTaskAndStaysOnToday() =
        calendarTest {
            task("late", day(-3))
            awaitTag(RowTags.missedMove("late"))

            tap(RowTags.missedMove("late"))
            until("moved") { line("late", TODAY) != null }
            await(hasTestTag(RowTags.row("late")))
            await(hasTestTag(UiTags.DAY_TITLE) and hasText("Today"))
        }

    @Test
    fun aLandscapePhoneShortensTheMonthInsteadOfCuttingIt() =
        calendarTest(640, 360) {
            calendar(CalendarView.MONTH)
            awaitTag(CalendarTags.CAL_TITLE)
            val layouts = mutableListOf<TextLayoutResult>()
            ui
                .onNodeWithTag(CalendarTags.CAL_TITLE)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val drawn = layouts.single()
            val words = drawn.layoutInput.text
            assertEquals("Dec 2026", words.text)
            assertTrue(!drawn.hasVisualOverflow, "the month title is cut off")
        }

    @Test
    fun aMouseDragDrawsALengthAndATapTakesHalfAnHour() =
        calendarTest(WIDE, TALL) {
            week()

            mouseDrag(at(day(-2), 9) + Offset(0f, 2f), at(day(-2), 10, 30) - Offset(0f, 2f))
            awaitTag(UiTags.START_FIELD)
            assertEquals("09:00" to "90", text(UiTags.START_FIELD) to text(UiTags.MINUTES_FIELD))
            ui.onAllNodes(hasText("Cancel"))[0].performClick()
            awaitGone(hasTestTag(UiTags.TITLE_FIELD))

            ui.onNodeWithTag(CalendarTags.WEEK_GRID).performMouseInput { click(at(day(1), 16, 40)) }
            awaitTag(UiTags.START_FIELD)
            assertEquals("16:30" to "30", text(UiTags.START_FIELD) to text(UiTags.MINUTES_FIELD))
            assertTrue(items().isEmpty())
        }

    @Test
    fun draggingABlockToAnotherDayMovesItAndUndoRestoresIt() =
        calendarTest(WIDE, TALL) {
            task("a", TODAY, LocalTime(9, 0), 60)
            week(CalendarTags.block("a", TODAY))

            touchDrag(at(TODAY, 9, 20), at(day(2), 11, 20))

            awaitTag(CalendarTags.block("a", day(2)))
            await(hasText("Undo"))
            assertEquals(OccurrenceStatus.MOVED, line("a", TODAY)?.status)
            assertEquals(LocalTime(11, 0), line("a", day(2))?.plannedStart)
            assertEquals(0, count(hasTestTag(CalendarTags.block("a", TODAY))))

            ui.onAllNodes(hasText("Undo"))[0].performClick()

            awaitTag(CalendarTags.block("a", TODAY))
            until("undone") { line("a", day(2)) == null }
            assertEquals(LocalTime(9, 0), line("a", TODAY)?.plannedStart)
            assertEquals(OccurrenceStatus.OPEN, line("a", TODAY)?.status)
        }

    @Test
    fun aTickedBlockIsDraggedAwayUntickedAndUndoTicksItAgain() =
        calendarTest(WIDE, TALL) {
            task("a", TODAY, LocalTime(9, 0), 60)
            data { planning.days.setStatus("a", TODAY, OccurrenceStatus.DONE) }
            week(CalendarTags.block("a", TODAY))

            touchDrag(at(TODAY, 9, 20), at(day(1), 9, 20))

            awaitTag(CalendarTags.block("a", day(1)))
            assertEquals(OccurrenceStatus.OPEN, line("a", day(1))?.status)
            await(hasText("Undo"))
            ui.onAllNodes(hasText("Undo"))[0].performClick()
            until("ticked again") { line("a", TODAY)?.status == OccurrenceStatus.DONE }
            awaitTag(CalendarTags.block("a", TODAY))
        }

    @Test
    fun aMouseDragMovesABlockAndItsBottomEdgeResizesIt() =
        calendarTest(WIDE, TALL) {
            task("a", TODAY, LocalTime(9, 0), 60)
            week(CalendarTags.block("a", TODAY))

            mouseDrag(at(TODAY, 9, 10), at(TODAY, 13, 10))
            until("moved") { line("a", TODAY)?.plannedStart == LocalTime(13, 0) }
            ui.waitForIdle()

            mouseDrag(at(TODAY, 13, 55), at(TODAY, 14, 25))
            until("resized") { line("a", TODAY)?.plannedMinutes == 90 }
            assertEquals(LocalTime(13, 0), line("a", TODAY)?.plannedStart)
        }

    @Test
    fun draggingAPlusOneDayLineUpALittleDoesNotThrowItBackIntoTheEvening() =
        // taller than usual: hour 26 has to be on screen
        calendarTest(WIDE, TALL + 400) {
            task("x", TODAY, LocalTime(23, 0), 180)
            task("late", TODAY, LocalTime(23, 0), 30)
            data { planning.timeline.setCascade(TODAY, false) }
            week(CalendarTags.block("late", TODAY))

            fun time() = line("late", TODAY)!!.let { it.plannedStart to it.startDayOffset }
            assertEquals(LocalTime(2, 0) to 1, time(), "setup: pushed past midnight")

            mouseDrag(at(TODAY, 26, 10), at(TODAY, 25, 55))
            Thread.sleep(500)
            ui.waitForIdle()
            assertEquals(LocalTime(2, 0) to 1, time())

            // dragged up as far as the day itself, it takes the time it is dropped on
            mouseDrag(at(TODAY, 26, 10), at(TODAY, 22, 10))
            until("moved into the day") { time() == LocalTime(22, 0) to 0 }
        }

    @Test
    fun aMouseDragThatTheSystemCancelsWritesNothing() =
        calendarTest(WIDE, TALL) {
            task("a", TODAY, LocalTime(9, 0), 60)
            week(CalendarTags.block("a", TODAY))
            val before = rows()

            ui.onNodeWithTag(CalendarTags.WEEK_GRID).performMouseInput {
                moveTo(at(TODAY, 9, 10))
                press()
                moveTo(at(day(1), 11, 10))
            }
            systemCancel()

            assertEquals(before, rows())
        }

    @Test
    fun aCancelledReorderInTheListWritesNothing() =
        calendarTest(420, 900) {
            task("a", TODAY)
            task("b", TODAY)
            awaitTag(RowTags.row("b"))
            val before = rows()
            val gap = bounds(RowTags.row("b")).top - bounds(RowTags.row("a")).top

            ui.onNodeWithTag(RowTags.handle("a"), useUnmergedTree = true).performTouchInput {
                down(center)
                advanceEventTime(LONG_PRESS_MS)
                move()
                repeat(8) { moveBy(Offset(0f, gap / 4)) }
            }
            systemCancel()

            assertEquals(before, rows())
        }

    @Test
    fun aHabitDroppedOnADayThatHasItIsRefusedWithAMessage() =
        calendarTest(WIDE, TALL) {
            habit("run", day(-3), LocalTime(7, 0), 30)
            week(CalendarTags.block("run", TODAY))
            val before = rows()

            touchDrag(at(TODAY, 7, 5), at(day(1), 7, 5))

            await(hasText("is already on", substring = true))
            assertEquals(before, rows())
        }

    @Test
    fun anUntimedChipIsDraggedToAnotherDayAndIntoTheGrid() =
        calendarTest(WIDE, TALL) {
            task("mail", TODAY)
            week(CalendarTags.allDayChip("mail", TODAY))
            val width = bounds(CalendarTags.weekHeader(TODAY)).width

            ui.onNodeWithTag(CalendarTags.allDayChip("mail", TODAY)).performTouchInput {
                down(center)
                advanceEventTime(LONG_PRESS_MS)
                move()
                moveBy(Offset(width, 0f))
                up()
            }
            awaitTag(CalendarTags.allDayChip("mail", day(1)))
            assertNull(line("mail", day(1))?.plannedStart)

            val chip = bounds(CalendarTags.allDayChip("mail", day(1)))
            val target = bounds(CalendarTags.WEEK_GRID).top + 10 * 60 * MINUTE + 5f
            ui.onNodeWithTag(CalendarTags.allDayChip("mail", day(1))).performMouseInput {
                moveTo(center)
                press()
                moveBy(Offset(0f, target - chip.center.y))
                release()
            }
            awaitTag(CalendarTags.block("mail", day(1)))
            assertEquals(LocalTime(10, 0), line("mail", day(1))?.plannedStart)
        }

    @Test
    fun withDayStartTwoAnItemAtOneIsAtTheBottomOfThePreviousDaysColumn() =
        calendarTest(WIDE, TALL) {
            data { planner.settings.update { Settings(dayStart = LocalTime(2, 0)) } }
            task("late", TODAY, LocalTime(1, 0), 30)
            week(CalendarTags.block("late", TODAY))

            val grid = bounds(CalendarTags.WEEK_GRID)
            val block = bounds(CalendarTags.block("late", TODAY))
            val header = bounds(CalendarTags.weekHeader(TODAY))
            // 01:00 is the 23rd hour of a day that starts at 02:00
            assertEquals(23 * 60 * MINUTE, block.top - grid.top, 1f)
            assertTrue(block.center.x in header.left..header.right)
            assertEquals(0, count(hasTestTag(CalendarTags.block("late", day(1)))))
        }

    @Test
    fun onAPhoneASwipeScrollsTheWeekAndOpensNothing() =
        calendarTest(360, 780) {
            task("a", TODAY, LocalTime(9, 0), 60)
            week(CalendarTags.block("a", TODAY))
            val before = rows()
            val start = position(CalendarTags.WEEK_GRID)

            ui.onNodeWithTag(CalendarTags.block("a", TODAY)).performTouchInput {
                swipe(center, center - Offset(0f, 150f), 300)
            }
            ui.waitForIdle()
            val up = position(CalendarTags.weekHeader(TODAY))
            assertTrue(position(CalendarTags.WEEK_GRID).y < start.y - 100f, "the grid scrolled up")

            ui.onNodeWithTag(CalendarTags.weekHeader(TODAY)).performTouchInput {
                swipe(center, center + Offset(150f, 0f), 300)
            }
            ui.waitForIdle()
            assertTrue(position(CalendarTags.weekHeader(TODAY)).x > up.x, "the week scrolled sideways")
            assertEquals(0, count(hasTestTag(UiTags.TITLE_FIELD)))
            assertEquals(before, rows())
        }

    @Test
    fun onAPhoneABlockHeldAtTheEdgeScrollsToADayThatWasOffScreen() =
        calendarTest(360, 780) {
            task("a", TODAY, LocalTime(9, 0), 60)
            week(CalendarTags.block("a", TODAY))
            val grid = bounds(CalendarTags.WEEK_GRID)
            val block = bounds(CalendarTags.block("a", TODAY))
            // the right edge of the screen, at the height of the block
            val before = position(CalendarTags.WEEK_GRID).x
            val edge = Offset(355f - grid.left, block.top - grid.top + 20f)
            val from = Offset(block.center.x - grid.left, edge.y)

            ui.onNodeWithTag(CalendarTags.WEEK_GRID).performTouchInput {
                down(from)
                advanceEventTime(LONG_PRESS_MS)
                move()
                moveTo(edge)
            }
            ui.waitForIdle()
            val scrolled = before - position(CalendarTags.WEEK_GRID).x
            assertTrue(scrolled > 0f, "scrolled by $scrolled")
            ui.onNodeWithTag(CalendarTags.WEEK_GRID).performTouchInput { up() }
            ui.waitForIdle()

            until("moved to Sunday") { line("a", day(3)) != null }
            assertEquals(LocalTime(9, 0), line("a", day(3))?.plannedStart)
        }

    @Test
    fun fromPlanListPutsATaskOrSubtaskInTheSlot() =
        calendarTest(WIDE, TALL) {
            task("parent", null, title = "Write thesis")
            data { planner.items.create(Item("sub", ItemKind.TASK, "Methods", parentId = "parent", sortKey = "b")) }
            week()

            tapGrid(at(day(-1), 15, 5))
            tap(CalendarTags.FROM_PLAN)
            tap(CalendarTags.planPick("sub"))

            awaitTag(CalendarTags.block("sub", day(-1)))
            assertEquals(LocalTime(15, 0), line("sub", day(-1))?.plannedStart)
            assertEquals(30, line("sub", day(-1))?.plannedMinutes)
            assertEquals(2, items().size)
        }

    @Test
    fun aHabitTakesTheTappedDateAsItsFirstDay() =
        calendarTest {
            calendar(CalendarView.MONTH)
            tap(CalendarTags.monthAdd(day(5)))
            tap(UiTags.option(ItemKind.HABIT.name))
            tap(UiTags.option("DAILY"))
            save("Stretch")

            val item = items().single()
            val schedule = data { planner.schedules.observeForItem(item.id).first() }.single()
            assertEquals(ItemKind.HABIT, item.kind)
            assertEquals(day(5), schedule.startDate)
            assertTrue(data { planner.occurrences.observeForItem(item.id).first() }.isEmpty())
            await(within(CalendarTags.monthCell(day(6)), "Stretch"))
            assertEquals(0, count(within(CalendarTags.monthCell(day(4)), "Stretch")))
        }

    @Test
    fun arrowsStepByDayAndWeekAndTReturnsToToday() =
        calendarTest(WIDE, 900) {
            week()
            val selected = { date: LocalDate ->
                ui
                    .onNodeWithTag(CalendarTags.weekHeader(date))
                    .fetchSemanticsNode()
                    .config
                    .getOrNull(SemanticsProperties.Selected) == true
            }
            assertTrue(selected(TODAY))

            fun press(key: Key) {
                ui.onNode(isRoot()).performKeyInput { pressKey(key) }
                ui.waitForIdle()
            }
            press(Key.DirectionRight)
            assertTrue(selected(day(1)))
            press(Key.DirectionDown)
            awaitTag(CalendarTags.weekHeader(day(8)))
            assertTrue(selected(day(8)))
            press(Key.DirectionUp)
            press(Key.DirectionLeft)
            awaitTag(CalendarTags.weekHeader(TODAY))
            assertTrue(selected(TODAY))
            press(Key.DirectionDown)
            press(Key.T)
            awaitTag(CalendarTags.weekHeader(TODAY))
            assertTrue(selected(TODAY))
        }

    @Test
    fun onItsSideWithAStatusBarAndDoubleFontTheWeekAndDayStayUsable() =
        calendarTest(780, 336, fontScale = 2f) {
            task("a", TODAY, LocalTime(9, 0), 60)
            task("mail", TODAY)

            fun assertTarget(tag: String) {
                val size =
                    ui
                        .onNodeWithTag(tag)
                        .fetchSemanticsNode()
                        .touchBoundsInRoot.size
                assertTrue(size.width >= 48 && size.height >= 48, "$tag is $size")
            }
            week(CalendarTags.allDayChip("mail", TODAY))

            val grid = bounds(CalendarTags.WEEK_GRID).height
            assertTrue(grid >= 96f, "only $grid dp of the grid show")
            listOf(
                CalendarTags.MODE_LIST,
                CalendarTags.calendarView("DAY"),
                CalendarTags.CAL_PREV,
                CalendarTags.CAL_TODAY,
                CalendarTags.weekHeader(TODAY),
                CalendarTags.allDayChip("mail", TODAY),
            ).forEach(::assertTarget)

            // the day's title and actions are in the shared row, and the lines below scroll into reach
            tap(CalendarTags.calendarView(CalendarView.DAY.name))
            await(hasTestTag(UiTags.DAY_TITLE) and hasText("Today"))
            tap(UiTags.DAY_NEXT)
            await(hasTestTag(UiTags.DAY_TITLE) and hasText("Tomorrow"))
            tap(UiTags.DAY_PREV)
            await(hasTestTag(CalendarTags.allDayChip("mail", TODAY)))
            listOf(UiTags.DAY_PREV, UiTags.DAY_NEXT, UiTags.DAY_MENU, CalendarTags.tick("mail", TODAY)).forEach(::assertTarget)
            assertTrue(bounds(CalendarTags.WEEK_GRID).height >= 48f, "no time grid in the day view")
            val bar = bounds(CalendarTags.MODE_LIST)
            val title = ui.onNodeWithTag(UiTags.DAY_TITLE, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertTrue(title.center.y in bar.top..bar.bottom, "one row")
            tap(CalendarTags.MODE_LIST)
            await(hasTestTag(RowTags.row("mail")))
        }

    @Test
    fun inAShortNarrowWindowTheSwitchesShareARowAndTheGridShows() =
        calendarTest(360, 420) {
            week()
            val list = bounds(CalendarTags.MODE_LIST)
            assertEquals(list.top, bounds(CalendarTags.calendarView("MONTH")).top, 1f)
            assertTrue(bounds(CalendarTags.WEEK_GRID).height >= 48f)
        }

    @Test
    fun inDarkModeWithDoubleFontEveryTargetIsAtLeast48() =
        calendarTest(360, 780, fontScale = 2f, dark = true) {
            habit("run", day(-10), LocalTime(9, 0), 15)
            task("mail", TODAY)

            fun assertTarget(tag: String) {
                awaitTag(tag)
                val size = ui.onNodeWithTag(tag).fetchSemanticsNode().size
                assertTrue(size.width >= 48 && size.height >= 48, "$tag is $size")
            }

            fun assertTouch(tag: String) {
                val size =
                    ui
                        .onNodeWithTag(tag)
                        .fetchSemanticsNode()
                        .touchBoundsInRoot.size
                assertTrue(size.width >= 48 && size.height >= 48, "$tag is $size")
            }
            calendar(CalendarView.MONTH)
            listOf(CalendarTags.monthCell(TODAY), CalendarTags.monthAdd(TODAY), CalendarTags.monthCell(day(-10))).forEach(::assertTarget)
            listOf(CalendarTags.CAL_PREV, CalendarTags.CAL_NEXT, CalendarTags.CAL_TODAY, UiTags.FAB).forEach(::assertTouch)
            listOf(CalendarTags.MODE_LIST, CalendarTags.calendarView("WEEK")).forEach(::assertTouch)

            tap(CalendarTags.calendarView(CalendarView.WEEK.name))
            listOf(
                CalendarTags.weekHeader(TODAY),
                CalendarTags.weekAllDay(TODAY),
                CalendarTags.allDayChip("mail", TODAY),
                CalendarTags.block("run", TODAY),
            ).forEach(::assertTarget)
            // the month and week titles are not cut off
            ui.onNodeWithTag(CalendarTags.CAL_TITLE).assertExists()

            tap(CalendarTags.calendarView(CalendarView.DAY.name))
            await(hasTestTag(CalendarTags.allDayChip("mail", TODAY)))
            assertTarget(CalendarTags.tick("mail", TODAY))
        }
}

/** T-032: the calendar's Day view, a one-column time grid with tick boxes (D68). */
class DayViewUiTest {
    private fun CalendarPhone.dayView(vararg awaited: String) {
        calendar(CalendarView.DAY)
        awaitTag(CalendarTags.WEEK_GRID)
        awaited.forEach { awaitTag(it) }
        ui.waitForIdle()
    }

    /** A point of the one column, right of any tick box, for a day that starts at midnight. */
    private fun CalendarPhone.slot(
        hour: Int,
        minute: Int = 0,
    ) = Offset(bounds(CalendarTags.WEEK_GRID).width * 0.75f, (hour * 60 + minute) * MINUTE)

    private fun CalendarPhone.assertBigAndOnScreen(
        tag: String,
        width: Int,
        height: Int,
    ) {
        awaitTag(tag)
        val touch = ui.onNodeWithTag(tag).fetchSemanticsNode().touchBoundsInRoot
        assertTrue(touch.width >= 48f && touch.height >= 48f, "$tag is ${touch.size} at $width x $height")
        assertTrue(
            touch.left >= -1f && touch.right <= width + 1f && touch.top >= -1f && touch.bottom <= height + 1f,
            "$tag is off a $width x $height screen at $touch",
        )
    }

    private fun CalendarPhone.tick(
        id: String,
        date: LocalDate = TODAY,
    ): String = CalendarTags.tick(id, date)

    @Test
    fun itIsOneColumnOfHoursWithoutTheListsButtons() =
        calendarTest(420, 900) {
            task("a", TODAY, LocalTime(9, 0), 60)
            task("mail", TODAY)
            dayView(CalendarTags.block("a", TODAY), CalendarTags.allDayChip("mail", TODAY))

            await(hasTestTag(UiTags.DAY_TITLE) and hasText("Today"))
            listOf(UiTags.DAY_PREV, UiTags.DAY_NEXT, UiTags.DAY_MENU, UiTags.FAB).forEach { awaitTag(it) }
            listOf(UiTags.CASCADE, RowTags.row("a"), RowTags.timer("a"), RowTags.tomorrow("a"), RowTags.more("a")).forEach {
                assertEquals(0, count(hasTestTag(it)), it)
            }
            assertEquals(0, count(hasTestTag(CalendarTags.weekHeader(TODAY))))
            assertEquals(1, count(hasText("09:00")))
            assertTrue(bounds(CalendarTags.block("a", TODAY)).width > 300f, "one column takes the width")
        }

    @Test
    fun theHoursStartAtTheDayStart() =
        calendarTest(420, 2_800) {
            data { planner.settings.update { Settings(dayStart = LocalTime(2, 30)) } }
            task("a", TODAY, LocalTime(2, 30), 60)
            dayView(CalendarTags.block("a", TODAY))

            await(hasText("02:30") and !hasAnyAncestor(hasTestTag(CalendarTags.block("a", TODAY))))
            assertEquals(position(CalendarTags.WEEK_GRID).y, position(CalendarTags.block("a", TODAY)).y, 1f)
        }

    @Test
    fun aTickBoxTicksAndUnticksThatDayWithoutOpeningTheItem() =
        calendarTest(420, 900) {
            habit("run", day(-10), LocalTime(9, 0), 30)
            task("mail", TODAY)
            dayView(CalendarTags.block("run", TODAY), CalendarTags.allDayChip("mail", TODAY))

            for (id in listOf("run", "mail")) {
                assertBigAndOnScreen(tick(id), 420, 900)
                tap(tick(id))
                until("$id ticked") { line(id, TODAY)?.status == OccurrenceStatus.DONE }
                tap(tick(id))
                until("$id unticked") { line(id, TODAY)?.status == OccurrenceStatus.OPEN }
            }
            assertEquals(0, count(hasTestTag(UiTags.BACK)))
            assertEquals(OccurrenceStatus.OPEN, line("run", day(1))?.status)

            tap(UiTags.DAY_NEXT)
            tap(tick("run", day(1)))
            until("tomorrow ticked") { line("run", day(1))?.status == OccurrenceStatus.DONE }
            assertEquals(OccurrenceStatus.OPEN, line("run", TODAY)?.status)
        }

    @Test
    fun everyLineOfTheListIsInTheDayView() =
        calendarTest(420, 2_800) {
            habit("run", day(-10), LocalTime(7, 0), 30)
            task("parent", TODAY, LocalTime(9, 0), 60)
            val sub = data { Commands.addSubtask(this, planner.items.get("parent")!!, "sub") }
            data { planning.backlog.addToDay(sub.id, TODAY) }
            for (id in listOf("mail", "done", "skip", "gone", "binned")) task(id, TODAY)
            task("night", TODAY, LocalTime(23, 0), 60)
            task("over", TODAY, LocalTime(23, 0), 30)
            task("late", day(-3))
            data {
                planning.days.setStatus("done", TODAY, OccurrenceStatus.DONE)
                planning.days.setStatus("skip", TODAY, OccurrenceStatus.SKIPPED)
                planning.days.startTimer("parent", TODAY)
                planning.days.moveToDate("gone", TODAY, day(1))
                planner.items.delete("binned")
            }
            assertEquals(1, line("over", TODAY)?.startDayOffset, "setup: pushed past midnight")
            tap(UiTags.NAV_SETTINGS)
            tap(UiTags.SHOW_DELETED)
            tap(UiTags.SHOW_MOVED)
            tap(UiTags.NAV_TODAY)

            // what the list shows
            val listed = listOf("run", "parent", sub.id, "mail", "done", "skip", "gone", "night", "over")
            listed.forEach { awaitTag(RowTags.row(it)) }
            awaitTag(RowTags.deleted("binned"))
            awaitTag(RowTags.missed("late"))

            dayView()
            listOf("run", "parent", "night", "over").forEach { awaitTag(CalendarTags.block(it, TODAY)) }
            listOf(sub.id, "mail", "done", "skip").forEach { awaitTag(CalendarTags.allDayChip(it, TODAY)) }
            listOf("gone", "binned").forEach { awaitTag(CalendarTags.ghostChip(it, TODAY)) }
            awaitTag(RowTags.missed("late"))
            listOf("run", "parent", "night", "over", sub.id, "mail", "done", "skip").forEach { awaitTag(tick(it)) }
            awaitTag(tick("late", day(-3)))
            ui.onNodeWithTag(tick("gone")).assertIsNotEnabled()
            assertEquals(0, count(hasTestTag(tick("binned"))))
            ui.onNodeWithTag(tick("done")).assertIsOn()
            ui.onNodeWithTag(tick("skip")).assertIsOff()
        }

    @Test
    fun aTapAddsALongPressMovesTheBottomEdgeResizesAndABlockOpens() =
        calendarTest(420, 2_800) {
            task("a", TODAY, LocalTime(9, 0), 60)
            task("mail", TODAY)
            dayView(CalendarTags.block("a", TODAY))

            tapGrid(slot(14, 10))
            awaitTag(UiTags.START_FIELD)
            assertEquals("14:00" to "30", text(UiTags.START_FIELD) to text(UiTags.MINUTES_FIELD))
            ui.onAllNodes(hasText("Cancel"))[0].performClick()
            awaitGone(hasTestTag(UiTags.TITLE_FIELD))

            touchDrag(slot(9, 20), slot(11, 20))
            until("moved") { line("a", TODAY)?.plannedStart == LocalTime(11, 0) }
            ui.waitForIdle()

            mouseDrag(slot(11, 55), slot(12, 25))
            until("resized") { line("a", TODAY)?.plannedMinutes == 90 }

            // an all-day chip dragged into the grid gets that time
            val grid = bounds(CalendarTags.WEEK_GRID)
            val chip = bounds(CalendarTags.allDayChip("mail", TODAY))
            val down = Offset(grid.width * 0.75f, grid.top + slot(16).y + 2f - chip.top)
            ui.onNodeWithTag(CalendarTags.allDayChip("mail", TODAY)).performMouseInput {
                val from = Offset(width * 0.75f, height / 2f)
                moveTo(from)
                press()
                for (i in 1..8) moveTo(from + (Offset(from.x, down.y) - from) * (i / 8f))
                release()
            }
            until("timed") { line("mail", TODAY)?.plannedStart == LocalTime(16, 0) }

            tap(CalendarTags.block("a", TODAY))
            awaitTag(UiTags.BACK)
        }

    @Test
    fun aResizeFollowsTheDaysCascadeSetting() =
        calendarTest(420, 2_800) {
            task("a", TODAY, LocalTime(9, 0), 60)
            task("b", TODAY, LocalTime(10, 0), 60)
            dayView(CalendarTags.block("b", TODAY))

            mouseDrag(slot(9, 55), slot(10, 25))
            until("b gave way") { line("b", TODAY)?.plannedStart == LocalTime(10, 30) }
            data { planning.timeline.setCascade(TODAY, false) }
            ui.waitForIdle()

            mouseDrag(slot(10, 25), slot(10, 55))
            until("a longer") { line("a", TODAY)?.plannedMinutes == 120 }
            assertEquals(LocalTime(10, 30), line("b", TODAY)?.plannedStart)
        }

    @Test
    fun aMissedTaskIsTickedMovedOrOpenedOnItsDayFromTheDayView() =
        calendarTest(420, 900) {
            task("one", day(-3))
            task("two", day(-3))
            task("three", day(-2))
            dayView(RowTags.missed("one"))

            tap(tick("one", day(-3)))
            until("ticked on its own day") { line("one", day(-3))?.status == OccurrenceStatus.DONE }
            awaitGone(hasTestTag(RowTags.missed("one")))

            tap(RowTags.missedMove("two"))
            until("moved") { line("two", TODAY) != null }
            awaitTag(CalendarTags.allDayChip("two", TODAY))

            tap(RowTags.missed("three"))
            await(hasTestTag(UiTags.DAY_TITLE) and hasText(Dates.dayTitle(day(-2), TODAY)))
            awaitTag(RowTags.row("three"))
        }

    @Test
    fun itStaysUsableOnSmallScreensOnItsSideAndWithLargeText() {
        val screens =
            listOf(
                Triple(320, 640, 1f),
                Triple(320, 640, 2f),
                Triple(640, 360, 1f),
                Triple(915, 412, 1f),
                Triple(640, 336, 2f),
                Triple(560, 336, 1f),
                Triple(360, 420, 1f),
            )
        for ((width, height, scale) in screens) {
            calendarTest(width, height, scale) {
                task("a", TODAY, LocalTime(7, 0), 30)
                task("mail", TODAY)
                dayView(CalendarTags.block("a", TODAY), CalendarTags.allDayChip("mail", TODAY))

                val grid = bounds(CalendarTags.WEEK_GRID).height
                assertTrue(grid >= 48f, "only $grid dp of the grid show at $width x $height x$scale")
                listOf(tick("mail"), tick("a"), UiTags.DAY_PREV, UiTags.DAY_NEXT, UiTags.DAY_MENU, UiTags.FAB)
                    .forEach { assertBigAndOnScreen(it, width, height) }
            }
        }
    }
}
