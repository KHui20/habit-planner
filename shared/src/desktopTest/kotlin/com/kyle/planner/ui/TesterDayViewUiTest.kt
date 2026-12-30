@file:Suppress(
    "LongMethod",
    "CyclomaticComplexMethod",
    "NestedBlockDepth",
    "TooManyFunctions",
    "MaxLineLength",
    "LargeClass",
    "DestructuringDeclarationWithTooManyEntries",
)
@file:OptIn(ExperimentalTestApi::class)

package com.kyle.planner.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.QuickAddDraft
import com.kyle.planner.ui.model.RepeatDraft
import com.kyle.planner.ui.model.RepeatKind
import kotlinx.coroutines.flow.first
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val HOLD = 1_000L

/** Pixels per minute of the grid at density 1. */
private const val MINUTE_PX = 1.6f

private fun phone(
    width: Int,
    height: Int,
    scale: Float = 1f,
    body: Phone.() -> Unit,
) = runDesktopComposeUiTest(width = width, height = height) {
    val phone = Phone(this, scale)
    try {
        phone.body()
    } finally {
        phone.close()
    }
}

/** T-032: the calendar's Day view against the List view, with real touches. */
class TesterDayViewUiTest {
    // ---------------------------------------------------------------- reading

    private fun Phone.tags(): List<String> {
        ui.waitForIdle()
        return ui.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().flatMap { root ->
            generateSequence(listOf(root)) { level -> level.flatMap { it.children }.takeIf { it.isNotEmpty() } }
                .flatten()
                .mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }
                .toList()
        }
    }

    private fun Phone.node(tag: String): SemanticsNode = ui.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()

    /** Every stored byte of the user's rows, as the change log counts it: unchanged means nothing was written. */
    private fun Phone.writes(): Int = data { planner.changes.all().size }

    private fun Phone.stored(): String =
        data {
            planner.db.itemQueries
                .selectAll()
                .executeAsList()
                .sortedBy { it.id }
                .joinToString("\n") { item ->
                    "$item " +
                        planner.db.occurrenceQueries
                            .selectForItem(item.id)
                            .executeAsList()
                            .sortedBy { it.id }
                }
        }

    private fun Phone.status(
        id: String,
        date: LocalDate,
    ): OccurrenceStatus? =
        data {
            planning.days
                .day(date)
                .lines
                .firstOrNull { it.item.id == id }
                ?.status
        }

    private fun Phone.occurrence(
        id: String,
        date: LocalDate = THU,
    ) = data {
        planning.days
            .day(date)
            .lines
            .first { it.item.id == id }
            .occurrence
    }

    // ---------------------------------------------------------------- touching

    private fun Phone.underTheButton(tag: String): Boolean =
        exists(hasTestTag(UiTags.FAB)) && node(UiTags.FAB).boundsInRoot.contains(node(tag).boundsInRoot.center)

    /**
     * Scrolls every scrolling ancestor until the node is as far in view as it can be; a line under the floating "+" is
     * scrolled on towards the top left, as a user would.
     */
    private fun Phone.bringIntoView(tag: String) {
        awaitTag(tag)
        scrollTo(tag, toStart = false)
        if (underTheButton(tag)) scrollTo(tag, toStart = true)
    }

    private fun Phone.scrollTo(
        tag: String,
        toStart: Boolean,
    ) {
        var parent = node(tag).parent
        while (parent != null) {
            val scroll = parent.config.getOrNull(SemanticsActions.ScrollBy)
            if (scroll != null) {
                val view = parent.boundsInRoot
                val at = node(tag).positionInRoot
                val size = node(tag).size

                fun delta(
                    start: Float,
                    length: Int,
                    low: Float,
                    high: Float,
                ) = when {
                    toStart -> start - low
                    start < low -> start - low
                    start + length > high -> minOf(start - low, start + length - high)
                    else -> 0f
                }
                val dx = delta(at.x, size.width, view.left, view.right)
                val dy = delta(at.y, size.height, view.top, view.bottom)
                if (dx != 0f || dy != 0f) {
                    ui.runOnIdle { scroll.action?.invoke(dx, dy) }
                    ui.waitForIdle()
                }
            }
            parent = parent.parent
        }
    }

    /** A finger on the middle of the node, where it really is: whatever lies on top gets the tap. */
    private fun Phone.finger(tag: String) {
        bringIntoView(tag)
        ui.onNodeWithTag(tag, useUnmergedTree = true).performTouchInput { click(center) }
        ui.waitForIdle()
    }

    private fun Phone.hold(
        tag: String,
        from: (width: Int, height: Int) -> Offset = { w, h -> Offset(w / 2f, h / 2f) },
        by: List<Offset> = emptyList(),
    ) {
        bringIntoView(tag)
        ui.onNodeWithTag(tag, useUnmergedTree = true).performTouchInput {
            var at = from(width, height)
            down(at)
            advanceEventTime(HOLD)
            move()
            by.forEach {
                at += it
                moveTo(at)
            }
            up()
        }
        ui.waitForIdle()
    }

    private fun Phone.swipe(
        tag: String,
        by: Offset,
    ) {
        bringIntoView(tag)
        ui.onNodeWithTag(tag, useUnmergedTree = true).performTouchInput {
            down(center)
            for (i in 1..6) moveTo(center + by * (i / 6f))
            up()
        }
        ui.waitForIdle()
    }

    private fun Phone.dayView() {
        tap(CalendarTags.MODE_CALENDAR)
        tap(CalendarTags.calendarView(CalendarView.DAY.name))
        awaitTag(CalendarTags.WEEK_GRID)
    }

    private fun Phone.listView() {
        tap(CalendarTags.MODE_LIST)
        awaitTag(UiTags.DAY_TITLE)
    }

    // ---------------------------------------------------------------- data

    private class Day(
        val ticked: List<Pair<String, LocalDate>>,
        val greyed: List<String>,
        val missed: List<String>,
    )

    /** Every kind of line a day can have; [extra] more untimed tasks to crowd the all-day row. */
    private fun Phone.crowdedDay(extra: Int = 0): Day {
        val moved = mutableListOf<String>()
        val names =
            data {
                suspend fun task(
                    title: String,
                    start: String = "",
                    minutes: String = "",
                    day: LocalDate = THU,
                ) = Commands.quickAdd(this, QuickAddDraft(title = title, start = start, minutes = minutes), day).id

                suspend fun habit(
                    title: String,
                    start: String,
                    repeat: RepeatDraft,
                    from: LocalDate,
                ) = Commands
                    .quickAdd(
                        this,
                        QuickAddDraft(title = title, kind = ItemKind.HABIT, start = start, minutes = "", repeat = repeat),
                        from,
                    ).id
                planning.timeline.setCascade(THU, false)
                val daily = RepeatDraft(RepeatKind.DAILY)
                habit("run", "07:00", daily, uiDay(-10))
                val met = habit("met", "", RepeatDraft(RepeatKind.TIMES_PER_WEEK, n = "1"), uiDay(-3))
                planning.days.setStatus(met, uiDay(-1), OccurrenceStatus.DONE)
                habit("swim", "18:00", RepeatDraft(RepeatKind.TIMES_PER_WEEK, n = "3"), uiDay(-3))
                // one-minute blocks, on top of each other and back to back
                listOf("09:00", "09:00", "09:00", "09:01", "09:02").forEachIndexed { i, at -> task("m$i", at, "1") }
                task("odd", "07:35", "50")
                val parent = Commands.quickAdd(this, QuickAddDraft(title = "parent", start = "12:00", minutes = "60"), THU)
                val sub = Commands.addSubtask(this, parent, "sub")
                planning.backlog.addToDay(sub.id, THU)
                val subsub = Commands.addSubtask(this, sub, "subsub")
                planning.backlog.addToDay(subsub.id, THU, LocalTime(12, 0), 30)
                task("mail")
                task("noon", "14:00")
                repeat(extra) { task("extra$it") }
                planning.days.setStatus(task("done"), THU, OccurrenceStatus.DONE)
                planning.days.setStatus(task("donetimed", "15:00", "45"), THU, OccurrenceStatus.DONE)
                planning.days.setStatus(task("skip"), THU, OccurrenceStatus.SKIPPED)
                planning.days.setStatus(task("skiptimed", "16:00", "30"), THU, OccurrenceStatus.SKIPPED)
                planning.timeline.setCascade(THU, true)
                task("night", "23:00", "60")
                task("over", "23:00", "30")
                for (title in listOf("gone", "gonetimed")) {
                    val id = task(title, if (title == "gone") "" else "17:00")
                    planning.days.moveToDate(id, THU, uiDay(1))
                    moved += id
                }
                val binned = task("binned", "19:00", "30")
                val binnedHabit = habit("binnedhabit", "", daily, uiDay(-2))
                val binnedPlain = task("binnedplain")
                for (id in listOf(binned, binnedHabit, binnedPlain)) {
                    planner.items.delete(id)
                    moved += id
                }
                listOf(task("late1", day = uiDay(-3)), task("late2", day = uiDay(-2)), task("late3", day = uiDay(-2)))
            }
        tap(UiTags.NAV_SETTINGS)
        tap(UiTags.SHOW_DELETED)
        tap(UiTags.SHOW_MOVED)
        tap(UiTags.NAV_TODAY)
        val lines = data { planning.days.day(THU) }
        val ticked = lines.lines.filter { !it.readOnly }.map { it.item.id to THU }
        return Day(ticked, moved, names)
    }

    private fun Phone.assertSameLines(day: Day) {
        val live = day.ticked.map { it.first }.toSet()
        listView()
        awaitTag(RowTags.row(day.ticked.first().first))
        day.greyed.take(2).forEach { id -> awaitTag(RowTags.row(id)) }
        day.greyed.drop(2).forEach { id -> awaitTag(RowTags.deleted(id)) }
        day.missed.forEach { awaitTag(RowTags.missed(it)) }
        val list = tags()
        val listRows = list.filter { it.startsWith("row_") }.map { it.removePrefix("row_") }.toSet()
        assertEquals(live + day.greyed.take(2), listRows, "the List view rows are not the day's lines")

        dayView()
        awaitTag(CalendarTags.block(day.ticked.first { it.first == id("run") }.first, THU))
        day.greyed.forEach { awaitTag(CalendarTags.ghostChip(it, THU)) }
        day.missed.forEach { awaitTag(RowTags.missed(it)) }
        val grid = tags()

        fun ids(prefix: String) = grid.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix).substringBeforeLast('_') }
        assertEquals(live, (ids("week_block_") + ids("week_chip_")).toSet(), "lines of Day view")
        assertEquals((ids("week_block_") + ids("week_chip_")).size, live.size, "a line drawn twice")
        assertEquals(day.greyed.toSet(), ids("week_ghost_").toSet(), "greyed lines of Day view")
        assertEquals(day.missed.toSet(), grid.filter { it.startsWith("missed_row_") }.map { it.removePrefix("missed_row_") }.toSet())
        // a tick box for each live line and each moved one (dead, as in the list), none for a deleted one
        val boxes = grid.filter { it.startsWith("day_tick_") }.map { it.removePrefix("day_tick_").substringBeforeLast('_') }
        assertEquals((live + day.greyed.take(2) + day.missed).toSet(), boxes.toSet())
    }

    /** The Undo button; on a narrow screen at large text it is inside the history menu. */
    private fun Phone.undo() {
        if (!exists(hasTestTag(UiTags.UNDO))) tap(UiTags.HISTORY_MENU)
        tap(UiTags.UNDO)
    }

    private fun Phone.messagesGone() {
        ui.mainClock.advanceTimeBy(12_000)
        ui.waitForIdle()
    }

    /** One line of each kind of [lines]: the touch-and-undo loops are slow. */
    private fun Phone.oneOfEachKind(lines: List<Pair<String, LocalDate>>): List<Pair<String, LocalDate>> {
        val kinds = setOf("run", "met", "m1", "parent", "sub", "subsub", "mail", "done", "donetimed", "skip", "skiptimed", "over", "late1")
        return lines.filter { (id, _) -> data { planner.items.get(id)!!.title } in kinds }
    }

    /** Each live line: its box, touched, ticks or unticks that line and nothing else; Undo takes it back. */
    private fun Phone.assertEveryBoxWorks(
        lines: List<Pair<String, LocalDate>>,
        size: String,
    ) {
        dayView()
        for ((id, date) in lines) {
            val title = data { planner.items.get(id)!!.title }
            val before = status(id, date)
            val rows = stored()
            val tag = CalendarTags.tick(id, date)
            bringIntoView(tag)
            val box = node(tag)
            assertTrue(box.size.width >= 48 && box.size.height >= 48, "$size: box of $title is ${box.size}")
            assertTrue(
                box.boundsInRoot.width >= 47.5f && box.boundsInRoot.height >= 47.5f,
                "$size: box of $title cannot be scrolled wholly into view: ${box.boundsInRoot}",
            )
            finger(tag)
            val wanted = if (before == OccurrenceStatus.DONE) OccurrenceStatus.OPEN else OccurrenceStatus.DONE
            try {
                ui.waitUntil("$title ticked", 5_000) { status(id, date) == wanted }
            } catch (timeout: androidx.compose.ui.test.ComposeTimeoutException) {
                throw AssertionError("$size: a touch on the box of $title did nothing (still $before)", timeout)
            }
            assertFalse(exists(hasTestTag(UiTags.BACK)), "$size: the box of $title opened the item")
            assertFalse(exists(hasTestTag(UiTags.TITLE_FIELD)), "$size: the box of $title opened quick add")
            undo()
            ui.waitUntil("$title undone", 5_000) { stored() == rows }
            messagesGone()
        }
    }

    // ---------------------------------------------------------------- reachability and ticking

    @Test
    fun aCrowdedDayShowsEveryListLineAndEveryBoxTicksItsOwnLine() =
        phone(360, 740) {
            val day = crowdedDay()
            assertEquals(1, data { planning.days.day(THU).lines }.count { it.occurrence.startDayOffset == 1 }, "setup: one +1 day line")
            assertSameLines(day)
            assertEveryBoxWorks(
                day.ticked +
                    day.missed.map {
                        it to
                            data {
                                planner.occurrences
                                    .observeForItem(it)
                                    .first()
                                    .single()
                                    .date
                            }
                    },
                "360x740",
            )
        }

    @Test
    fun aBoxInDayViewWritesExactlyWhatTheListsBoxWrites() =
        phone(420, 900) {
            val day = crowdedDay()
            val different = mutableListOf<String>()
            for ((id, date) in oneOfEachKind(day.ticked)) {
                val title = data { planner.items.get(id)!!.title }
                val start = stored()
                dayView()
                finger(CalendarTags.tick(id, date))
                ui.waitUntil("day view wrote $title", 5_000) { stored() != start }
                val byDay = stored()
                undo()
                ui.waitUntil("undone $title", 5_000) { stored() == start }
                messagesGone()
                listView()
                tap(RowTags.check(id))
                ui.waitUntil("list wrote $title", 5_000) { stored() != start }
                if (stored() != byDay) different += title
                undo()
                ui.waitUntil("undone again $title", 5_000) { stored() == start }
                messagesGone()
            }
            assertEquals(emptyList(), different)
        }

    @Test
    fun smallScreensLargeTextAndLandscapeStillReachAndTickEverything() {
        for ((size, scale) in listOf((320 to 480) to 1.3f, (568 to 320) to 1f)) {
            phone(size.first, size.second, scale) {
                val day = crowdedDay(extra = 4)
                val name = "${size.first}x${size.second} at ${scale}x"
                dayView()
                awaitTag(CalendarTags.block(day.ticked.first { it.first == id("run") }.first, THU))
                val grid = node(CalendarTags.WEEK_GRID).boundsInRoot
                println("$name: ${grid.height} dp of the grid show")
                assertTrue(grid.height >= 48f, "$name: only ${grid.height} dp of the grid show")
                val missed =
                    day.missed.map {
                        it to
                            data {
                                planner.occurrences
                                    .observeForItem(it)
                                    .first()
                                    .single()
                                    .date
                            }
                    }
                assertEveryBoxWorks(oneOfEachKind(day.ticked + missed), name)
            }
        }
    }

    // ---------------------------------------------------------------- no write from other gestures

    @Test
    fun gesturesMeantForSomethingElseWriteNothing() =
        phone(420, 900) {
            val (short, odd, mail, late) =
                data {
                    fun draft(
                        title: String,
                        start: String = "",
                        minutes: String = "",
                    ) = QuickAddDraft(title = title, start = start, minutes = minutes)
                    listOf(
                        Commands.quickAdd(this, draft("short", "07:05", "1"), THU).id,
                        Commands.quickAdd(this, draft("odd", "08:10", "50"), THU).id,
                        Commands.quickAdd(this, draft("mail"), THU).id,
                        Commands.quickAdd(this, draft("late"), uiDay(-2)).id,
                    )
                }
            dayView()
            awaitTag(CalendarTags.block(short, THU))
            val rows = stored()
            val log = writes()

            fun unchanged(what: String) {
                Thread.sleep(150)
                ui.waitForIdle()
                assertEquals(log, writes(), "$what wrote")
                assertEquals(rows, stored(), "$what wrote")
            }

            val right: (Int, Int) -> Offset = { w, h -> Offset(w * 0.7f, h / 2f) }
            val blocks = listOf(CalendarTags.block(short, THU), CalendarTags.block(odd, THU))
            val boxes = listOf(short, odd, mail).map { CalendarTags.tick(it, THU) } + CalendarTags.tick(late, uiDay(-2))

            boxes.forEach {
                // a Missed row's box has no drag under it: a long press there is an ordinary press, as in the list
                if (!it.startsWith("day_tick_$late")) {
                    hold(it)
                    unchanged("a long press on $it")
                    hold(it, by = listOf(Offset(0f, 3f), Offset(0f, -3f)))
                    unchanged("a shaky long press on $it")
                }
                swipe(it, Offset(0f, -200f))
                unchanged("a swipe up from $it")
                swipe(it, Offset(0f, 200f))
                unchanged("a swipe down from $it")
                swipe(it, Offset(150f, 0f))
                unchanged("a swipe sideways from $it")
                assertFalse(exists(hasTestTag(UiTags.TITLE_FIELD)), "quick add opened by $it")
            }
            blocks.forEach {
                hold(it, right)
                unchanged("a long press on $it")
                hold(it, right, listOf(Offset(0f, 5f), Offset(0f, -9f), Offset(0f, 4f)))
                unchanged("a shaky long press on $it")
                swipe(it, Offset(0f, -250f))
                unchanged("a swipe up from $it")
                swipe(it, Offset(0f, 250f))
                unchanged("a swipe down from $it")
                swipe(it, Offset(-200f, 0f))
                unchanged("a swipe sideways from $it")
                hold(it, right, listOf(Offset(150f, 0f), Offset(100f, 0f)))
                unchanged("a sideways drag of $it (one column)")
                hold(it, right, listOf(Offset(-350f, 0f)))
                unchanged("a drag of $it to the left edge")
                assertFalse(exists(hasTestTag(UiTags.BACK)), "$it opened by a drag")
            }
            // into the all-day lines and let go: no time change
            bringIntoView(blocks[1])
            val up = node(CalendarTags.weekAllDay(THU)).boundsInRoot.center.y - node(blocks[1]).positionInRoot.y - 25f
            hold(blocks[1], right, listOf(Offset(0f, up)))
            unchanged("a block dragged up into the all-day lines")

            val chip = CalendarTags.allDayChip(mail, THU)
            hold(chip, right)
            unchanged("a long press on the chip")
            hold(chip, right, listOf(Offset(0f, 40f), Offset(0f, -40f)))
            unchanged("a chip picked up and put back")
            hold(chip, right, listOf(Offset(150f, 0f)))
            unchanged("a chip dragged sideways")
            hold(RowTags.missed(late), right, listOf(Offset(0f, 300f)))
            unchanged("a drag from a Missed row")
            swipe(RowTags.missed(late), Offset(0f, -100f))
            unchanged("a swipe on a Missed row")
            assertFalse(exists(hasTestTag(UiTags.TITLE_FIELD)))

            // the body of a block and of a chip opens the item, and writes nothing
            for (tag in blocks + chip) {
                if (exists(hasTestTag(UiTags.BACK))) tap(UiTags.BACK)
                bringIntoView(tag)
                ui.onNodeWithTag(tag, useUnmergedTree = true).performTouchInput { click(Offset(width * 0.7f, height / 2f)) }
                ui.waitForIdle()
                awaitTag(UiTags.BACK)
                unchanged("opening $tag")
                tap(UiTags.BACK)
                awaitTag(CalendarTags.WEEK_GRID)
            }
        }

    // ---------------------------------------------------------------- drags write what they show

    private fun Phone.label(tag: String): String = node(tag).config.getOrNull(SemanticsProperties.ContentDescription)!!.joinToString()

    private fun LocalTime.minute() = hour * 60 + minute

    @Test
    fun draggingAndResizingWriteTheTimesTheBlockThenShowsAndUndoPutsThemBack() =
        phone(420, 2_700) {
            val (short, other) =
                data {
                    planning.timeline.setCascade(THU, false)
                    listOf(
                        Commands.quickAdd(this, QuickAddDraft(title = "short", start = "07:05", minutes = "1"), THU).id,
                        Commands.quickAdd(this, QuickAddDraft(title = "other", start = "08:00", minutes = "60"), THU).id,
                    )
                }
            dayView()
            val tag = CalendarTags.block(short, THU)
            awaitTag(tag)
            val rows = stored()
            val right: (Int, Int) -> Offset = { w, _ -> Offset(w * 0.7f, 8f) }

            hold(tag, right, listOf(Offset(0f, 60 * MINUTE_PX)))
            ui.waitUntil("moved", 5_000) { occurrence(short).plannedStart != LocalTime(7, 5) }
            var now = occurrence(short)
            assertEquals(0, now.plannedStart!!.minute % 15, "snapped to a quarter: ${now.plannedStart}")
            assertTrue(now.plannedStart!!.minute() in (8 * 60)..(8 * 60 + 15), "moved an hour: ${now.plannedStart}")
            assertEquals(1, now.plannedMinutes, "a move changed the length")
            assertTrue(label(tag).contains(now.plannedStart.toString()), "the block shows ${label(tag)}, stored ${now.plannedStart}")
            assertEquals(LocalTime(8, 0), occurrence(other).plannedStart, "cascade is off")
            undo()
            ui.waitUntil("undone", 5_000) { stored() == rows }

            // the bottom edge
            hold(tag, { w, h -> Offset(w * 0.7f, h - 3f) }, listOf(Offset(0f, 60 * MINUTE_PX)))
            ui.waitUntil("resized", 5_000) { occurrence(short).plannedMinutes != 1 }
            now = occurrence(short)
            assertEquals(LocalTime(7, 5), now.plannedStart, "a resize moved the start")
            val end = now.plannedStart!!.minute() + now.plannedMinutes!!
            assertEquals(0, end % 15, "the end snaps to a quarter: $end")
            assertTrue(end in (8 * 60)..(8 * 60 + 15), "an hour longer: $end")
            val shown = "%02d:%02d".format(end / 60, end % 60)
            assertTrue(label(tag).contains(shown), "the block shows ${label(tag)}, stored end $shown")
            undo()
            ui.waitUntil("undone", 5_000) { stored() == rows }

            // with cascade on, the day's setting is followed
            data { planning.timeline.setCascade(THU, true) }
            val block = CalendarTags.block(other, THU)
            hold(tag, right, listOf(Offset(0f, 55 * MINUTE_PX)))
            ui.waitUntil("moved onto the other", 5_000) { occurrence(short).plannedStart != LocalTime(7, 5) }
            awaitTag(block)
            val pushed = occurrence(other).plannedStart!!
            val first = occurrence(short).plannedStart!!.minute() + 1
            println("short now ${occurrence(short).plannedStart}, other $pushed")
            assertTrue(label(block).contains(pushed.toString()), "the other block shows ${label(block)}, stored $pushed")
            assertTrue(pushed.minute() >= first || pushed == LocalTime(8, 0))
            assertTrue(
                (node(tag).positionInRoot.y - node(CalendarTags.WEEK_GRID).positionInRoot.y).roundToInt() ==
                    (occurrence(short).plannedStart!!.minute() * MINUTE_PX).roundToInt(),
            )
        }
}
