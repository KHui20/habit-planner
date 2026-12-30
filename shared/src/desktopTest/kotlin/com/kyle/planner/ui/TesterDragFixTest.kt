@file:Suppress("FunctionNaming", "LongMethod", "MaxLineLength", "NestedBlockDepth", "CyclomaticComplexMethod", "TooManyFunctions")
@file:OptIn(ExperimentalTestApi::class)

package com.kyle.planner.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import com.kyle.planner.data.JvmDriverFactory
import com.kyle.planner.data.Planner
import com.kyle.planner.data.TestClock
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.CalendarGrid
import com.kyle.planner.ui.model.InMemoryDevicePrefs
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val PX_PER_MINUTE = 1.6f
private const val DAY = 1440
private const val COLUMNS = 14

/**
 * T-026 changed where a dragged block lands when it starts past the end of its day ("+1 day"). A wrong landing changes
 * the user's data, so: the arithmetic against the old one over every day start, then real drags and Undo.
 */
class TesterDragFixTest {
    /** `movedStart` as released in 0.1.1 and up to T-025. */
    private fun before(
        start: Int,
        delta: Float,
        offset: Int,
    ): Int {
        if ((delta / 15).roundToInt() == 0) return start
        val moved = (floor((start + delta + 7.5f + offset) / 15).toInt() * 15 - offset).coerceIn(0, DAY - 15)
        return if (delta > 0) maxOf(moved, start) else moved
    }

    @Test
    fun theNewArithmeticDiffersOnlyWhereTheDragStaysPastTheEndOfTheDay() {
        val wrong = mutableListOf<String>()
        var changed = 0
        for (half in 0 until 48) {
            val dayStart = LocalTime(half / 2, half % 2 * 30)
            val offset = half * 30
            for (start in 0 until 2 * DAY step 5) {
                var step = -2 * DAY * 2
                while (step <= 2 * DAY * 2) {
                    val delta = step / 2f
                    step += 7
                    val now = CalendarGrid.movedStart(start, delta, dayStart)
                    val old = before(start, delta, offset)
                    val aimed = floor((start + delta + 7.5f + offset) / 15).toInt() * 15 - offset
                    val staysPast = start >= DAY && old != start && aimed >= DAY
                    if (now != old) changed++
                    val bad =
                        when {
                            // anywhere a drag from past the end has not reached the day, nothing moves
                            start >= DAY && aimed >= DAY -> now != start
                            now != old -> !staysPast
                            else -> false
                        } ||
                            // never against the drag, never further than the drag, always settable or untouched
                            (delta < 0 && now > start) ||
                            (delta > 0 && now < start) ||
                            abs(now - start) > abs(delta) + 7.5f ||
                            (now != start && now !in 0..DAY - 15)
                    if (bad && wrong.size < 8) wrong += "day start $dayStart, start $start, delta $delta: $now (was $old)"
                }
            }
        }
        assertEquals(emptyList<String>(), wrong)
        assertTrue(changed > 0, "the sweep never reached the changed case")
    }

    // ---------------- on the real week view ----------------

    private val thursday = THU
    private val friday = uiDay(1)

    private class Week(
        val ui: ComposeUiTest,
        val dayStart: LocalTime,
    ) {
        private val file = Files.createTempDirectory("drag").resolve("planner.db")
        private val driver = JvmDriverFactory(file).create()
        private val ids = AtomicInteger()
        val planner = Planner(driver, TestClock(UI_NOW), { TimeZone.UTC }, ids = { "d-${ids.incrementAndGet()}" })
        val env = AppEnv(planner, { TimeZone.UTC }, InMemoryDevicePrefs())

        /** An item on [date] at [time] "+1 day", as a cascade leaves a line pushed past the end of the day. */
        fun late(
            id: String,
            date: LocalDate,
            time: LocalTime,
            minutes: Int,
            offset: Int = 1,
        ) = runBlocking {
            planner.items.create(Item(id, ItemKind.TASK, id, sortKey = id))
            env.planning.backlog.addToDay(id, date, time, minutes)
            planner.occurrences.update(id, date) { it.copy(plannedStart = time, startDayOffset = offset) }
        }

        /** Every column of the rows as the app shows them: an undone add stays behind as a tombstone. */
        fun rows(table: String): List<String> {
            val live = if (table == "occurrence") " WHERE deleted = 0" else ""
            return driver.executeQuery(null, "SELECT * FROM $table$live ORDER BY 1, 2", ::read, 0).value
        }

        private fun read(cursor: SqlCursor): QueryResult<List<String>> {
            val out = mutableListOf<String>()
            while (cursor.next().value) {
                out += (0 until COLUMNS).mapNotNull { runCatching { cursor.getString(it) ?: "null" }.getOrNull() }.joinToString("|")
            }
            return QueryResult.Value(out)
        }

        fun time(
            id: String,
            date: LocalDate,
        ) = runBlocking {
            planner.occurrences.get(id, date)?.let { Triple(it.plannedStart, it.startDayOffset, it.status.name) }
        }

        fun undoDepth() = planner.writer.history.state.value.undo.size

        fun open() {
            ui.setContent { App { env } }
            tap(CalendarTags.MODE_CALENDAR)
            tap(CalendarTags.calendarView(CalendarView.WEEK.name))
        }

        fun tap(tag: String) {
            ui.waitUntil(timeoutMillis = 10_000) { ui.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }
            ui.onAllNodes(hasTestTag(tag)).onFirst().performClick()
            ui.waitForIdle()
        }

        fun await(tag: String) =
            ui.waitUntil("shown $tag", 10_000) { ui.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }

        /** The grid point in [date]'s column, [minute] logical minutes after the day start. */
        fun at(
            date: LocalDate,
            minute: Int,
        ): Offset {
            val header = ui.onNodeWithTag(CalendarTags.weekHeader(date)).fetchSemanticsNode().boundsInRoot
            val grid = ui.onNodeWithTag(CalendarTags.WEEK_GRID).fetchSemanticsNode().boundsInRoot
            return Offset(header.center.x - grid.left, minute * PX_PER_MINUTE)
        }

        fun drag(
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
            Thread.sleep(300)
            ui.waitForIdle()
        }

        /** Waits for the app's write. */
        fun until(
            what: String,
            condition: () -> Boolean,
        ) = ui.waitUntil(what, 10_000) { condition() }
    }

    private fun week(
        dayStart: LocalTime,
        cascade: Boolean,
        arrange: Week.() -> Unit,
        body: Week.() -> Unit,
    ) = runDesktopComposeUiTest(width = 900, height = 3_300) {
        val week = Week(this, dayStart)
        runBlocking {
            week.planner.settings.update { it.copy(dayStart = dayStart) }
            week.planner.writer.history
                .clear()
        }
        week.arrange()
        runBlocking {
            week.env.planning.timeline
                .setCascade(thursday, cascade)
            week.env.planning.timeline
                .setCascade(friday, cascade)
        }
        week.open()
        week.body()
    }

    /**
     * A line 2 hours past the end of Thursday: small drags up do nothing, a sideways drag keeps "+1 day", a drag up
     * onto the day sets the time it is dropped on, and Undo gives back every occurrence row.
     */
    private fun scenario(
        dayStart: LocalTime,
        cascade: Boolean,
    ) {
        val startClock = LocalTime((dayStart.hour + 2) % 24, dayStart.minute)
        val late = DAY + 120
        week(dayStart, cascade, { late("late", thursday, startClock, 60) }) {
            val label = "day start $dayStart, cascade $cascade"
            await(CalendarTags.block("late", thursday))
            val grab = late + 20
            val occurrences = rows("occurrence")
            val log = rows("change_log").size
            val depth = undoDepth()
            assertEquals(Triple(startClock, 1, "OPEN"), time("late", thursday), label)

            // up by a quarter, half an hour, two hours: never reaching the day
            for (up in listOf(15, 30, 110)) {
                drag(at(thursday, grab), at(thursday, grab - up))
                assertEquals(occurrences, rows("occurrence"), "$label: dragged up $up min")
            }
            // down as well
            drag(at(thursday, grab), at(thursday, grab + 30))
            assertEquals(occurrences, rows("occurrence"), "$label: dragged down")
            assertEquals(log, rows("change_log").size, "$label: nothing was written")
            assertEquals(depth, undoDepth(), "$label: nothing to undo")

            // sideways with a little upward slip: the day changes, the time and "+1 day" stay
            drag(at(thursday, grab), at(friday, grab - 30))
            until("$label: moved to Friday") { time("late", friday)?.third == "OPEN" }
            assertEquals(Triple(startClock, 1, "OPEN"), time("late", friday), "$label: after the move")
            assertEquals("MOVED", time("late", thursday)?.third, label)
            tap(UiTags.UNDO)
            until("$label: move undone, is ${rows("occurrence")}") { rows("occurrence") == occurrences }

            // up onto the day itself: 23 hours 0 of the logical day, exactly where it is dropped
            await(CalendarTags.block("late", thursday))
            val target = 22 * 60
            drag(at(thursday, grab), at(thursday, target + 20))
            val expectedClock = LocalTime((dayStart.hour + 22) % 24, dayStart.minute)
            until("$label: retimed, is ${time("late", thursday)}") { time("late", thursday) == Triple(expectedClock, 0, "OPEN") }
            val retimed = rows("occurrence")
            tap(UiTags.UNDO)
            until("$label: retime undone, is ${time("late", thursday)}") { rows("occurrence") == occurrences }
            tap(UiTags.REDO)
            until("$label: redone") { rows("occurrence") == retimed }
        }
    }

    @Test
    fun midnightDayStartWithoutCascade() = scenario(LocalTime(0, 0), cascade = false)

    @Test
    fun midnightDayStartWithCascade() = scenario(LocalTime(0, 0), cascade = true)

    @Test
    fun twoOClockDayStart() = scenario(LocalTime(2, 0), cascade = false)

    @Test
    fun halfPastFourDayStartWithCascade() = scenario(LocalTime(4, 30), cascade = true)

    @Test
    fun noonDayStart() = scenario(LocalTime(12, 0), cascade = false)

    /** With cascade on, dragging a late line up onto a taken time: whatever it does, one Undo restores every row. */
    @Test
    fun cascadeOntoATakenTimeIsUndoneExactly() =
        week(LocalTime(0, 0), cascade = true, {
            runBlocking {
                planner.items.create(Item("busy", ItemKind.TASK, "busy", sortKey = "busy"))
                env.planning.backlog.addToDay("busy", thursday, LocalTime(21, 0), 180)
            }
            late("late", thursday, LocalTime(2, 0), 60)
        }) {
            await(CalendarTags.block("late", thursday))
            val occurrences = rows("occurrence")
            val depth = undoDepth()
            drag(at(thursday, DAY + 140), at(thursday, 22 * 60 + 20))
            // "busy" ends at midnight, so the dropped line can only go after it
            val after = time("late", thursday)
            println("cascade drop onto a taken time: $after, rows changed=${occurrences != rows("occurrence")}")
            assertEquals(Triple(LocalTime(21, 0), 0, "OPEN"), time("busy", thursday), "the other line is not moved")
            if (occurrences != rows("occurrence")) {
                assertEquals(depth + 1, undoDepth())
                tap(UiTags.UNDO)
                until("undone") { rows("occurrence") == occurrences }
            }
        }
}
