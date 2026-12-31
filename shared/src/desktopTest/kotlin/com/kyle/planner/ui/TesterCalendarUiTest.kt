@file:Suppress("FunctionNaming", "TooManyFunctions", "LargeClass", "ComplexCondition", "MaxLineLength")
@file:OptIn(ExperimentalTestApi::class)

package com.kyle.planner.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val WAIT_MS = 15_000L
private const val HOLD_MS = 1_000L

/** Pixels per minute of the week grid at density 1 (96 dp an hour). */
private const val PX = 1.6f

/** 2026-12-24, a Thursday; its week is Mon 21 to Sun 27. */
private val NOW = LocalDate(2026, 12, 24)

private fun d(offset: Int) = NOW.plus(offset, DateTimeUnit.DAY)

private class Cal(
    val ui: ComposeUiTest,
    fontScale: Float,
    dark: Boolean,
) {
    private val ids = AtomicInteger()
    val dir: Path = Files.createTempDirectory("tester-cal")
    private val driver = JvmDriverFactory(dir.resolve("planner.db")).create()
    val env =
        AppEnv(
            Planner(driver, TestClock(TestPlanner.START_MS), { TimeZone.UTC }, ids = { "c-${ids.incrementAndGet()}" }),
            { TimeZone.UTC },
        )
    private var registry by mutableStateOf(SaveableStateRegistry(null) { true })
    private var alive by mutableStateOf(true)

    init {
        ui.setContent {
            if (alive) {
                CompositionLocalProvider(
                    LocalDensity provides Density(1f, fontScale),
                    LocalSaveableStateRegistry provides registry,
                ) { App(darkTheme = dark) { env } }
            }
        }
    }

    /** What an Android activity recreation (rotation) does: save the state, drop the composition, build it again. */
    fun saveAndRestore() {
        var saved: Map<String, List<Any?>> = emptyMap()
        ui.runOnIdle {
            saved = registry.performSave()
            alive = false
        }
        ui.waitForIdle()
        ui.runOnIdle {
            registry = SaveableStateRegistry(saved) { true }
            alive = true
        }
        ui.waitForIdle()
    }

    /** ACTION_CANCEL: AndroidComposeView answers it with exactly this call (desktop's test `cancel()` does nothing). */
    @OptIn(InternalComposeUiApi::class)
    fun systemCancel() {
        ui.runOnUiThread { (ui as SkikoComposeUiTest).scene.cancelPointerInput() }
        ui.waitForIdle()
    }

    fun close() = driver.close()

    /** Every row of the tables that hold the user's data, column by column. */
    fun tables(): Map<String, List<Map<String, String?>>> =
        listOf("item", "project", "schedule", "settings", "day_setting", "occurrence", "time_entry").associateWith { table ->
            val columns =
                driver
                    .executeQuery(null, "PRAGMA table_info($table)", { c ->
                        val names = mutableListOf<String>()
                        while (c.next().value) names += c.getString(1)!!
                        QueryResult.Value(names)
                    }, 0)
                    .value
            driver
                .executeQuery(null, "SELECT ${columns.joinToString()} FROM $table ORDER BY ${columns.first()}", { c ->
                    val rows = mutableListOf<Map<String, String?>>()
                    while (c.next().value) rows += columns.indices.associate { columns[it] to c.getString(it) }
                    QueryResult.Value(rows)
                }, 0)
                .value
        }

    fun <T> data(block: suspend AppEnv.() -> T): T = runBlocking { env.block() }

    /** A digest of every file of the database (journal files included). */
    fun files(): Map<String, String> =
        dir.toFile().listFiles()!!.sortedBy { it.name }.associate { f ->
            f.name to
                MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
        }

    fun task(
        id: String,
        date: LocalDate?,
        start: LocalTime? = null,
        minutes: Int? = null,
    ) = data {
        planner.items.create(Item(id, ItemKind.TASK, id, sortKey = id))
        if (date != null) planning.backlog.addToDay(id, date, start, minutes)
    }

    fun habit(
        id: String,
        from: LocalDate,
        start: LocalTime? = null,
        minutes: Int? = null,
        rule: Recurrence = Recurrence.Daily,
        end: LocalDate? = null,
    ) = data {
        planner.items.create(Item(id, ItemKind.HABIT, id, defaultStartTime = start, defaultMinutes = minutes, sortKey = id))
        planner.schedules.create(Schedule("s-$id", id, rule, from, end))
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

    fun items() = data { planner.items.observeAll().first() }

    fun occurrences(id: String) = data { planner.occurrences.observeForItem(id).first() }

    fun schedules(id: String) = data { planner.schedules.observeForItem(id).first() }

    // ---- looking ----

    fun count(m: SemanticsMatcher) = ui.onAllNodes(m, useUnmergedTree = true).fetchSemanticsNodes().size

    fun exists(tag: String) = count(hasTestTag(tag)) > 0

    fun await(m: SemanticsMatcher) = ui.waitUntil("shown: ${m.description}", WAIT_MS) { count(m) > 0 }

    fun awaitTag(tag: String) = await(hasTestTag(tag))

    fun awaitNoTag(tag: String) = ui.waitUntil("gone: $tag", WAIT_MS) { count(hasTestTag(tag)) == 0 }

    fun until(
        what: String,
        c: () -> Boolean,
    ) = ui.waitUntil(what, WAIT_MS) { c() }

    fun bounds(tag: String) = ui.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    fun position(tag: String) = ui.onNodeWithTag(tag).fetchSemanticsNode().positionInRoot

    fun text(tag: String): String =
        ui
            .onNodeWithTag(tag)
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.EditableText)
            ?.text
            .orEmpty()

    fun title(): String =
        ui
            .onNodeWithTag(CalendarTags.CAL_TITLE)
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.Text)
            ?.joinToString()
            .orEmpty()

    // ---- touching ----

    fun tap(tag: String) {
        awaitTag(tag)
        val node = ui.onNodeWithTag(tag)
        runCatching { node.performScrollTo() }
        node.performClick()
        ui.waitForIdle()
    }

    fun tapText(text: String) {
        await(hasText(text))
        ui.onAllNodes(hasText(text))[0].performClick()
        ui.waitForIdle()
    }

    fun longPress(tag: String) {
        awaitTag(tag)
        ui.onNodeWithTag(tag).performTouchInput {
            down(center)
            advanceEventTime(HOLD_MS)
            up()
        }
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

    fun at(
        date: LocalDate,
        hour: Int,
        minute: Int = 0,
    ): Offset {
        val x = bounds(CalendarTags.weekHeader(date)).center.x - bounds(CalendarTags.WEEK_GRID).left
        return Offset(x, (hour * 60 + minute) * PX)
    }

    fun touchDrag(
        from: Offset,
        to: Offset,
        cancel: Boolean = false,
    ) {
        ui.onNodeWithTag(CalendarTags.WEEK_GRID).performTouchInput {
            down(from)
            advanceEventTime(HOLD_MS)
            move()
            for (i in 1..8) moveTo(from + (to - from) * (i / 8f))
            if (!cancel) up()
        }
        if (cancel) {
            systemCancel()
            ui.onNodeWithTag(CalendarTags.WEEK_GRID).performTouchInput { cancel() }
        }
        ui.waitForIdle()
    }

    fun mouseDrag(
        from: Offset,
        to: Offset,
        cancel: Boolean = false,
    ) {
        ui.onNodeWithTag(CalendarTags.WEEK_GRID).performMouseInput {
            moveTo(from)
            press()
            for (i in 1..8) moveTo(from + (to - from) * (i / 8f))
            if (!cancel) release()
        }
        if (cancel) {
            systemCancel()
            ui.onNodeWithTag(CalendarTags.WEEK_GRID).performMouseInput { cancel() }
        }
        ui.waitForIdle()
    }

    fun key(k: Key) {
        val node = if (exists(CalendarTags.CAL_TITLE)) CalendarTags.CAL_TITLE else UiTags.DAY_TITLE
        ui.onNodeWithTag(node, useUnmergedTree = true).performKeyInput { pressKey(k) }
        ui.waitForIdle()
    }

    fun save(title: String) {
        awaitTag(UiTags.TITLE_FIELD)
        ui.onNodeWithTag(UiTags.TITLE_FIELD).performTextInput(title)
        ui.onNodeWithTag(UiTags.SAVE).performSemanticsAction(SemanticsActions.OnClick)
        awaitNoTag(UiTags.TITLE_FIELD)
    }

    fun cancelDialog() {
        await(hasText("Cancel"))
        ui.onAllNodes(hasText("Cancel"))[0].performSemanticsAction(SemanticsActions.OnClick)
        ui.waitForIdle()
        awaitNoTag(UiTags.TITLE_FIELD)
    }

    fun idOf(title: String) = items().single { it.title == title }.id
}

private fun cal(
    width: Int = 900,
    height: Int = 2_800,
    fontScale: Float = 1f,
    dark: Boolean = false,
    body: Cal.() -> Unit,
) = runDesktopComposeUiTest(width = width, height = height) {
    val c = Cal(this, fontScale, dark)
    try {
        c.body()
    } finally {
        c.close()
    }
}

/** Independent attacks on the T-016 calendar through the real screens. */
class TesterCalendarUiTest {
    // ------------------------------------------------------------------ drag cancel

    /** A drag the system takes away (ACTION_CANCEL: notification shade, a call, the back gesture) must write nothing. */
    @Test
    fun aCancelledTouchDragOfABlockWritesNothing() =
        cal {
            task("a", NOW, LocalTime(9, 0), 60)
            week(CalendarTags.block("a", NOW))
            val before = files()

            touchDrag(at(NOW, 9, 20), at(d(2), 11, 20), cancel = true)
            Thread.sleep(500)
            ui.waitForIdle()

            assertEquals(OccurrenceStatus.OPEN, line("a", NOW)?.status, "the cancelled drag moved the line")
            assertEquals(before, files())
        }

    /** Control for [Cal.systemCancel]: Compose's own click handling must see a cancel, not a release. */
    @Test
    fun aCancelledPressOnABlockOpensNothing() =
        cal {
            task("a", NOW, LocalTime(9, 0), 60)
            week(CalendarTags.block("a", NOW))
            ui.onNodeWithTag(CalendarTags.block("a", NOW)).performTouchInput { down(center) }
            systemCancel()
            ui.onNodeWithTag(CalendarTags.block("a", NOW)).performTouchInput { cancel() }
            Thread.sleep(300)
            ui.waitForIdle()
            assertTrue(!exists(UiTags.BACK), "the cancel was taken as a click")
        }

    @Test
    fun aCancelledTouchResizeWritesNothing() =
        cal {
            task("a", NOW, LocalTime(9, 0), 60)
            week(CalendarTags.block("a", NOW))
            val before = files()

            touchDrag(at(NOW, 9, 55), at(NOW, 11, 55), cancel = true)
            Thread.sleep(500)
            ui.waitForIdle()

            assertEquals(60, line("a", NOW)?.plannedMinutes, "the cancelled drag resized the line")
            assertEquals(before, files())
        }

    @Test
    fun aCancelledDragOnEmptyGridOpensNoDialog() =
        cal {
            week()
            touchDrag(at(NOW, 14), at(NOW, 15), cancel = true)
            Thread.sleep(500)
            ui.waitForIdle()
            assertTrue(!exists(UiTags.TITLE_FIELD), "the cancelled drag opened quick add")
        }

    @Test
    fun aCancelledDragOfAnAllDayChipWritesNothing() =
        cal {
            task("mail", NOW)
            week(CalendarTags.allDayChip("mail", NOW))
            val before = files()
            val width = bounds(CalendarTags.weekHeader(NOW)).width

            ui.onNodeWithTag(CalendarTags.allDayChip("mail", NOW)).performTouchInput {
                down(center)
                advanceEventTime(HOLD_MS)
                move()
                moveBy(Offset(width, 0f))
            }
            systemCancel()
            Thread.sleep(500)
            ui.waitForIdle()

            assertEquals(before, files(), "the cancelled drag moved the chip")
        }

    // ------------------------------------------------------------------ browsing writes nothing

    /** A quick swipe over the Day view's grid: it scrolls, and writes nothing. */
    private fun Cal.flickDayGrid() {
        ui.onNodeWithTag(CalendarTags.WEEK_GRID).performTouchInput {
            down(Offset(200f, height / 2f))
            for (i in 1..6) moveTo(Offset(200f - 25f * i, height / 2f - 30f * i))
            up()
        }
        ui.waitForIdle()
    }

    @Test
    fun heavyBrowsingOfAllViewsLeavesTheDatabaseFilesByteIdentical() =
        cal(420, 900) {
            habit("run", d(-200), LocalTime(7, 0), 30)
            habit("gym", d(-200), LocalTime(18, 0), 60, Recurrence.TimesPerWeek(3))
            habit("old", d(-90), rule = Recurrence.EveryNDays(3, d(-90)), end = d(-10))
            task("rent", NOW, LocalTime(9, 0), 60)
            task("past", d(-40))
            data { planning.days.setStatus("past", d(-40), OccurrenceStatus.DONE) }
            tap(CalendarTags.MODE_CALENDAR)
            awaitTag(CalendarTags.CAL_TITLE)
            ui.waitForIdle()
            val before = files()

            calendar(CalendarView.MONTH)
            repeat(14) { tap(CalendarTags.CAL_PREV) }
            repeat(28) { tap(CalendarTags.CAL_NEXT) }
            tap(CalendarTags.CAL_TODAY)
            tap(CalendarTags.monthCell(d(-3)))
            // the Day view is a grid (D68): that day's line, on its date
            awaitTag(CalendarTags.block("run", d(-3)))
            repeat(5) { tap(UiTags.DAY_PREV) }
            repeat(9) { tap(UiTags.DAY_NEXT) }
            tap(CalendarTags.calendarView(CalendarView.WEEK.name))
            awaitTag(CalendarTags.WEEK_GRID)
            repeat(8) { tap(CalendarTags.CAL_PREV) }
            repeat(16) { tap(CalendarTags.CAL_NEXT) }
            tap(CalendarTags.CAL_TODAY)
            listOf(Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown, Key.T).forEach { key(it) }
            ui.onNodeWithTag(CalendarTags.WEEK_GRID).performTouchInput {
                down(Offset(200f, 900f))
                for (i in 1..6) moveTo(Offset(200f - 25f * i, 900f - 40f * i))
                up()
            }
            ui.waitForIdle()
            // item details and back
            tap(CalendarTags.weekHeader(NOW))
            // the week's columns are gone and the day's line is there
            awaitNoTag(CalendarTags.weekHeader(NOW))
            awaitTag(CalendarTags.block("rent", NOW))
            flickDayGrid()
            tap(CalendarTags.calendarView(CalendarView.WEEK.name))
            awaitTag(CalendarTags.block("rent", NOW))
            tap(CalendarTags.block("rent", NOW))
            awaitTag(UiTags.BACK)
            tap(UiTags.BACK)
            awaitTag(CalendarTags.WEEK_GRID)
            // quick add and From Plan, cancelled
            tap(UiTags.FAB)
            awaitTag(UiTags.TITLE_FIELD)
            cancelDialog()
            tap(UiTags.FAB)
            tap(CalendarTags.FROM_PLAN)
            tapText("Cancel")
            tap(CalendarTags.calendarView(CalendarView.MONTH.name))
            tap(CalendarTags.monthAdd(d(-1)))
            awaitTag(UiTags.TITLE_FIELD)
            cancelDialog()
            longPress(CalendarTags.monthCell(d(1)))
            awaitTag(UiTags.TITLE_FIELD)
            cancelDialog()
            tap(CalendarTags.MODE_LIST)

            Thread.sleep(500)
            assertEquals(before, files())
        }

    // ------------------------------------------------------------------ adding from every entry point

    /** (entry, date, expected start, expected duration) for one way of opening quick add. */
    private fun Cal.addThrough(
        entry: String,
        date: LocalDate,
    ): Pair<String, String> {
        when (entry) {
            "month+" -> {
                calendar(CalendarView.MONTH)
                tap(CalendarTags.monthAdd(date))
            }
            "monthLong" -> {
                calendar(CalendarView.MONTH)
                longPress(CalendarTags.monthCell(date))
            }
            "monthFab" -> {
                calendar(CalendarView.MONTH)
                tap(CalendarTags.monthCell(date))
                tap(CalendarTags.calendarView(CalendarView.MONTH.name))
                tap(UiTags.FAB)
            }
            "dayFab" -> {
                calendar(CalendarView.MONTH)
                tap(CalendarTags.monthCell(date))
                // the day's hours load off the main thread; a click sent while they arrive is sometimes not delivered
                awaitTag(CalendarTags.WEEK_GRID)
                tap(UiTags.FAB)
            }
            "weekAllDay" -> {
                week(CalendarTags.weekAllDay(date))
                ui.onNodeWithTag(CalendarTags.weekAllDay(date)).performTouchInput { click(Offset(center.x, height - 3f)) }
                ui.waitForIdle()
            }
            "weekTap" -> {
                week(CalendarTags.weekHeader(date))
                ui.onNodeWithTag(CalendarTags.WEEK_GRID).performTouchInput { click(at(date, 15, 40)) }
                ui.waitForIdle()
            }
            "weekLongPress" -> {
                week(CalendarTags.weekHeader(date))
                val point = at(date, 5, 40)
                ui.onNodeWithTag(CalendarTags.WEEK_GRID).performTouchInput {
                    down(point)
                    advanceEventTime(HOLD_MS)
                    up()
                }
                ui.waitForIdle()
            }
            "weekDragUp" -> {
                week(CalendarTags.weekHeader(date))
                touchDrag(at(date, 16, 43), at(date, 15, 17))
            }
            "weekFab" -> {
                week(CalendarTags.weekHeader(date))
                tap(CalendarTags.weekHeader(date))
                tap(CalendarTags.calendarView(CalendarView.WEEK.name))
                tap(UiTags.FAB)
            }
        }
        runCatching { awaitTag(UiTags.TITLE_FIELD) }.onFailure { error("$entry $date opened no quick add") }
        if (!exists(UiTags.START_FIELD)) error("$entry $date: quick add without a start field")
        return text(UiTags.START_FIELD) to text(UiTags.MINUTES_FIELD)
    }

    private val expected =
        mapOf(
            "weekAllDay" to ("" to ""),
            "month+" to ("" to ""),
            "monthLong" to ("" to ""),
            "monthFab" to ("" to ""),
            "dayFab" to ("" to ""),
            "weekTap" to ("15:30" to "30"),
            "weekLongPress" to ("05:30" to "30"),
            "weekDragUp" to ("15:15" to "90"),
            "weekFab" to ("" to ""),
        )

    private fun entryPoints(date: LocalDate) =
        cal {
            val failures = mutableListOf<String>()
            expected.entries.forEachIndexed { n, (entry, fields) ->
                val got = addThrough(entry, date)
                if (got != fields) failures += "$entry $date: fields $got, expected $fields"
                save("t$n")
                val id = idOf("t$n")
                val stored = occurrences(id)
                val start = fields.first.takeIf { it.isNotEmpty() }?.let { LocalTime.parse(it) }
                if (stored.size != 1 || stored.single().date != date || (start != null && stored.single().plannedStart != start)) {
                    failures += "$entry $date: stored ${stored.map { Triple(it.date, it.plannedStart, it.plannedMinutes) }}"
                }
                tap(CalendarTags.MODE_LIST)
            }
            assertTrue(failures.isEmpty(), failures.joinToString("\n"))
        }

    @Test
    fun everyEntryPointAddsToThePastDateItWasOpenedFor() = entryPoints(d(-2))

    @Test
    fun everyEntryPointAddsToToday() = entryPoints(NOW)

    @Test
    fun everyEntryPointAddsToTheFutureDateItWasOpenedFor() = entryPoints(d(3))

    @Test
    fun cancellingQuickAddFromEveryEntryPointWritesNothing() =
        cal {
            tap(CalendarTags.MODE_CALENDAR)
            val before = files()
            expected.keys.forEach {
                addThrough(it, d(-2))
                ui.onNodeWithTag(UiTags.TITLE_FIELD).performTextInput("never")
                cancelDialog()
                tap(CalendarTags.MODE_LIST)
            }
            assertEquals(before, files())
        }

    @Test
    fun aHabitFromTheCalendarStartsOnTheTappedDateForEveryRepeatKind() =
        cal {
            val date = d(-2) // Tuesday
            val failures = mutableListOf<String>()
            listOf("Daily", "Days of week", "Every N days", "N per week").forEachIndexed { n, label ->
                calendar(CalendarView.MONTH)
                tap(CalendarTags.monthAdd(date))
                awaitTag(UiTags.TITLE_FIELD)
                tapText("Habit")
                val chip = ui.onAllNodes(hasText(label)).fetchSemanticsNodes()
                if (chip.isEmpty()) {
                    failures += "no '$label' choice"
                    cancelDialog()
                } else {
                    ui.onAllNodes(hasText(label))[0].performScrollTo()
                    tapText(label)
                    save("h$n")
                    val id = idOf("h$n")
                    val s = schedules(id).single()
                    if (s.startDate != date) failures += "$label: starts ${s.startDate}"
                    if (line(id, date) == null) failures += "$label: not on $date (${s.rule})"
                    if (line(id, date.plus(-1, DateTimeUnit.DAY)) != null) failures += "$label: also on the day before"
                }
                tap(CalendarTags.MODE_LIST)
            }
            assertTrue(failures.isEmpty(), failures.joinToString("\n"))
        }

    @Test
    fun aRepeatPickerIsShownForAHabitAndNotForgottenWhenTheWeekdayIsTheTappedOne() =
        cal {
            calendar(CalendarView.MONTH)
            tap(CalendarTags.monthAdd(d(5))) // Tuesday the 29th
            awaitTag(UiTags.TITLE_FIELD)
            tapText("Habit")
            await(hasText("Days of week"))
            ui.onAllNodes(hasText("Days of week"))[0].performScrollTo()
            tapText("Days of week")
            save("tue")
            assertEquals(Recurrence.Weekdays(setOf(DayOfWeek.TUESDAY)), schedules(idOf("tue")).single().rule)
        }

    @Test
    fun fromPlanListUsesTheDateAndSlotOfEveryKindOfEntryPointAndCancelWritesNothing() =
        cal {
            listOf("p1", "p2", "p3").forEach { task(it, null) }
            tap(CalendarTags.MODE_CALENDAR)
            val before = files()
            addThrough("weekTap", d(-2))
            tap(CalendarTags.FROM_PLAN)
            awaitTag(CalendarTags.planPick("p1"))
            tapText("Cancel")
            assertEquals(before, files())
            tap(CalendarTags.MODE_LIST)

            listOf(Triple("weekDragUp", d(-2), "p1"), Triple("month+", d(-1), "p2"), Triple("dayFab", d(4), "p3"))
                .forEach { (entry, date, id) ->
                    addThrough(entry, date)
                    tap(CalendarTags.FROM_PLAN)
                    tap(CalendarTags.planPick(id))
                    until("placed $id") { line(id, date) != null }
                    tap(CalendarTags.MODE_LIST)
                }
            assertEquals(LocalTime(15, 15) to 90, line("p1", d(-2))!!.let { it.plannedStart to it.plannedMinutes })
            assertEquals(null, line("p2", d(-1))!!.plannedStart)
            assertEquals(listOf(d(4)), occurrences("p3").map { it.date })
        }

    // ------------------------------------------------------------------ move, resize

    @Test
    fun draggingAProjectedOccurrenceStoresOnlyTheMoveAndUndoShowsItAgain() =
        cal {
            habit("yoga", d(-7), LocalTime(6, 0), 30, Recurrence.Weekdays(setOf(DayOfWeek.THURSDAY)))
            week(CalendarTags.block("yoga", NOW))
            assertEquals(0, occurrences("yoga").size)

            mouseDrag(at(NOW, 6, 5), at(d(1), 8, 5))
            awaitTag(CalendarTags.block("yoga", d(1)))
            assertEquals(OccurrenceStatus.MOVED, line("yoga", NOW)?.status)
            assertEquals(LocalTime(8, 0), line("yoga", d(1))?.plannedStart)
            assertEquals(2, occurrences("yoga").size)

            tapText("Undo")
            awaitTag(CalendarTags.block("yoga", NOW))
            until("copy gone") { line("yoga", d(1)) == null }
            assertEquals(LocalTime(6, 0), line("yoga", NOW)?.plannedStart)
            assertEquals(OccurrenceStatus.OPEN, line("yoga", NOW)?.status)
            // and the other weeks are untouched
            tap(CalendarTags.CAL_NEXT)
            awaitTag(CalendarTags.block("yoga", d(7)))
        }

    @Test
    fun cascadeOnPushesAndUndoSettlesWhileCascadeOffMovesOnlyTheLine() =
        cal {
            task("a", NOW, LocalTime(9, 0), 60)
            task("b", d(1), LocalTime(11, 0), 60)
            task("c", d(1), LocalTime(12, 0), 30)
            week(CalendarTags.block("a", NOW), CalendarTags.block("b", d(1)))
            val before = listOf(line("a", NOW), line("b", d(1)), line("c", d(1))).map { it!!.plannedStart to it.plannedMinutes }

            mouseDrag(at(NOW, 9, 10), at(d(1), 11, 10))
            awaitTag(CalendarTags.block("a", d(1)))
            assertEquals(LocalTime(12, 0), line("a", d(1))?.plannedStart)
            assertEquals(LocalTime(11, 0), line("b", d(1))?.plannedStart)
            assertEquals(LocalTime(13, 0), line("c", d(1))?.plannedStart)
            tapText("Undo")
            awaitTag(CalendarTags.block("a", NOW))
            until("settled") { line("c", d(1))?.plannedStart == LocalTime(12, 0) }
            assertEquals(before, listOf(line("a", NOW), line("b", d(1)), line("c", d(1))).map { it!!.plannedStart to it.plannedMinutes })

            data { planning.timeline.setCascade(d(1), false) }
            ui.waitForIdle()
            mouseDrag(at(NOW, 9, 10), at(d(1), 11, 10))
            awaitTag(CalendarTags.block("a", d(1)))
            assertEquals(LocalTime(11, 0), line("a", d(1))?.plannedStart)
            assertEquals(LocalTime(11, 0), line("b", d(1))?.plannedStart)
            assertEquals(LocalTime(12, 0), line("c", d(1))?.plannedStart)
        }

    @Test
    fun resizingStopsAtAQuarterHourAndFollowsCascade() =
        cal {
            task("a", NOW, LocalTime(9, 0), 60)
            task("b", NOW, LocalTime(10, 0), 60)
            week(CalendarTags.block("a", NOW))

            mouseDrag(at(NOW, 9, 55), at(NOW, 7, 0))
            until("shortest") { line("a", NOW)?.plannedMinutes == 15 }
            assertEquals(LocalTime(9, 0), line("a", NOW)?.plannedStart)
            ui.waitForIdle()
            // drawn 30 minutes long; grab its edge and pull down two hours
            mouseDrag(at(NOW, 9, 27), at(NOW, 11, 27))
            until("longer") { (line("a", NOW)?.plannedMinutes ?: 0) > 60 }
            val a = line("a", NOW)!!
            assertEquals(0, a.plannedMinutes!! % 15)
            val end = 9 * 60 + a.plannedMinutes!!
            assertEquals(LocalTime(end / 60, end % 60), line("b", NOW)?.plannedStart, "b follows with cascade on")
        }

    /** D51 (round 2): ticked lines are dragged, arrive unticked and Undo ticks them again; skipped lines still stay. */
    @Test
    fun aSkippedBlockStaysAndATickedOneMovesUntickedAndUndoTicksItAgain() =
        cal {
            task("a", NOW, LocalTime(9, 0), 60)
            habit("s", d(-3), LocalTime(13, 0), 30)
            data {
                planning.days.setStatus("a", NOW, OccurrenceStatus.DONE)
                planning.days.setStatus("s", NOW, OccurrenceStatus.SKIPPED)
            }
            week(CalendarTags.block("a", NOW), CalendarTags.block("s", NOW))
            val before = files()

            touchDrag(at(NOW, 13, 10), at(d(2), 13, 10))
            await(hasText("Unskip it first", substring = true))
            assertEquals(before, files())

            val tables = tables()
            val ticked = line("a", NOW)!!
            assertEquals(OccurrenceStatus.DONE, ticked.status)
            assertTrue(ticked.completedAt != null)

            touchDrag(at(NOW, 9, 10), at(d(2), 9, 10))
            awaitTag(CalendarTags.block("a", d(2)))
            awaitNoTag(CalendarTags.block("a", NOW))
            val arrived = line("a", d(2))!!
            assertEquals(OccurrenceStatus.OPEN to null, arrived.status to arrived.completedAt, "arrives unticked")
            assertEquals(ticked.plannedStart to ticked.plannedMinutes, arrived.plannedStart to arrived.plannedMinutes)
            val left = line("a", NOW)!!
            assertEquals(OccurrenceStatus.MOVED, left.status)
            assertEquals(d(2), left.movedTo)
            assertEquals(ticked.completedAt, left.completedAt, "the tick is remembered")
            // only the two rows of the moved item are written
            val whileMoved = tables()
            assertEquals(tables - "occurrence", whileMoved - "occurrence")
            val others = { t: Map<String, List<Map<String, String?>>> -> t.getValue("occurrence").filter { it["item_id"] != "a" } }
            assertEquals(others(tables), others(whileMoved))

            tapText("Undo")
            awaitTag(CalendarTags.block("a", NOW))
            until("copy gone") { line("a", d(2)) == null }
            assertEquals(ticked, line("a", NOW), "tick, completion time and everything else are back")

            // the database is as before the drag, except for the tombstone of the line that was dragged away again
            val after = tables()
            assertEquals(tables - "occurrence", after - "occurrence")
            val (tombstones, rows) = after.getValue("occurrence").partition { it["id"] == "a:${d(2)}" }
            assertEquals(tables.getValue("occurrence"), rows)
            assertEquals(listOf("1"), tombstones.map { it["deleted"] })
        }

    @Test
    fun aTickedBlockDraggedBackIsTickedAgainAndACancelledOrTouchedOneIsNot() =
        cal {
            task("a", NOW, LocalTime(9, 0), 60)
            data { planning.days.setStatus("a", NOW, OccurrenceStatus.DONE) }
            week(CalendarTags.block("a", NOW))
            val ticked = line("a", NOW)!!
            val before = files()

            touchDrag(at(NOW, 9, 10), at(d(2), 9, 10), cancel = true)
            assertEquals(before, files(), "a cancelled drag of a ticked block writes nothing")

            mouseDrag(at(NOW, 9, 10), at(d(1), 9, 10))
            awaitTag(CalendarTags.block("a", d(1)))
            mouseDrag(at(d(1), 9, 10), at(NOW, 9, 10))
            awaitTag(CalendarTags.block("a", NOW))
            until("back") { line("a", d(1)) == null }
            assertEquals(ticked, line("a", NOW))

            // ticked on the new day: the snackbar's Undo and a drag back are both refused
            mouseDrag(at(NOW, 9, 10), at(d(2), 9, 10))
            awaitTag(CalendarTags.block("a", d(2)))
            await(hasText("Undo"))
            data { planning.days.setStatus("a", d(2), OccurrenceStatus.DONE) }
            ui.waitForIdle()
            val moved = files()
            tapText("Undo")
            await(hasText("Can't undo"))
            mouseDrag(at(d(2), 9, 10), at(NOW, 9, 10))
            await(hasText("It was moved away from", substring = true))
            assertEquals(moved, files())
        }

    @Test
    fun dayStartTwoMovesAcrossMidnightStayOnTheLogicalDay() =
        cal {
            data { planner.settings.update { Settings(dayStart = LocalTime(2, 0)) } }
            task("n", NOW, LocalTime(23, 30), 30)
            week(CalendarTags.block("n", NOW))
            // grid row 0 is 02:00; 23:30 is 21.5 hours down
            val x = at(NOW, 0).x

            fun y(minute: Int) = Offset(x, minute * PX)

            mouseDrag(y(21 * 60 + 40), y(22 * 60 + 40))
            until("moved") { line("n", NOW)?.plannedStart == LocalTime(0, 30) }
            assertEquals(0, line("n", NOW)?.startDayOffset)
            ui.waitForIdle()
            // further down than the end of the logical day: stops at 01:45, still the same day
            mouseDrag(y(22 * 60 + 40), y(30 * 60))
            until("clamped") { line("n", NOW)?.plannedStart == LocalTime(1, 45) }
            assertEquals(NOW, line("n", NOW)?.date)
            assertEquals(0, line("n", NOW)?.startDayOffset)

            // a tap in the small hours belongs to the column it was tapped in
            ui.onNodeWithTag(CalendarTags.WEEK_GRID).performTouchInput {
                click(Offset(at(d(1), 0).x, (23 * 60 + 5) * PX))
            }
            awaitTag(UiTags.TITLE_FIELD)
            assertEquals("01:00", text(UiTags.START_FIELD))
            save("late")
            val o = occurrences(idOf("late")).single()
            assertEquals(Triple(d(1), LocalTime(1, 0), 0), Triple(o.date, o.plannedStart, o.startDayOffset))
        }

    /** A "+1 day" line dragged downwards must not end up earlier than it was. */
    @Test
    fun draggingAPlusOneDayLineDownNeverMovesItEarlier() =
        cal {
            task("x", NOW, LocalTime(23, 0), 60)
            task("late", NOW, LocalTime(23, 0), 30)
            data { planning.timeline.setCascade(NOW, false) }
            week(CalendarTags.block("late", NOW))
            val before = line("late", NOW)!!
            assertEquals(LocalTime(0, 0) to 1, before.plannedStart to before.startDayOffset, "setup: pushed past midnight")

            mouseDrag(at(NOW, 24, 10), at(NOW, 24, 40))
            Thread.sleep(500)
            ui.waitForIdle()

            val after = line("late", NOW)!!

            fun minute(o: Occurrence) = o.startDayOffset * 1440 + o.plannedStart!!.hour * 60 + o.plannedStart!!.minute
            assertTrue(
                minute(after) >= minute(before),
                "dragged down from ${before.plannedStart} +${before.startDayOffset}, landed at " +
                    "${after.plannedStart} +${after.startDayOffset}",
            )
        }

    @Test
    fun movingACopyBackOntoItsOriginalDayIsAnUndoAtTheDroppedTime() =
        cal {
            habit("run", d(-7), LocalTime(7, 0), 30, Recurrence.Weekdays(setOf(DayOfWeek.THURSDAY)))
            week(CalendarTags.block("run", NOW))
            mouseDrag(at(NOW, 7, 5), at(d(1), 7, 5))
            awaitTag(CalendarTags.block("run", d(1)))
            mouseDrag(at(d(1), 7, 5), at(NOW, 10, 5))
            awaitTag(CalendarTags.block("run", NOW))
            until("back") { line("run", d(1)) == null }
            assertEquals(OccurrenceStatus.OPEN, line("run", NOW)?.status)
            assertEquals(LocalTime(10, 0), line("run", NOW)?.plannedStart)
        }

    // ------------------------------------------------------------------ swipes scroll, clicks open

    private fun Cal.swipe(
        tag: String,
        dx: Float,
        dy: Float,
    ) {
        ui.onNodeWithTag(tag).performTouchInput {
            val from = center
            down(from)
            for (i in 1..10) {
                advanceEventTime(16)
                moveTo(from + Offset(dx, dy) * (i / 10f))
            }
            up()
        }
        ui.waitForIdle()
    }

    @Test
    fun aSwipeThatStartsOnABlockOrChipScrollsAndChangesNothing() =
        cal(360, 640) {
            task("a", NOW, LocalTime(9, 0), 120)
            task("mail", NOW)
            week(CalendarTags.block("a", NOW), CalendarTags.allDayChip("mail", NOW))
            val before = files()

            var at = position(CalendarTags.WEEK_GRID)
            swipe(CalendarTags.block("a", NOW), 0f, -120f)
            assertTrue(position(CalendarTags.WEEK_GRID).y < at.y - 40f, "vertical swipe on a block did not scroll")

            at = position(CalendarTags.WEEK_GRID)
            swipe(CalendarTags.block("a", NOW), 90f, 0f)
            assertTrue(position(CalendarTags.WEEK_GRID).x > at.x + 30f, "sideways swipe on a block did not scroll")

            at = position(CalendarTags.WEEK_GRID)
            swipe(CalendarTags.allDayChip("mail", NOW), 90f, 0f)
            assertTrue(position(CalendarTags.WEEK_GRID).x > at.x + 30f, "sideways swipe on a chip did not scroll")

            assertTrue(!exists(UiTags.BACK) && !exists(UiTags.TITLE_FIELD), "a swipe opened something")
            assertEquals(before, files())
        }

    @Test
    fun aClickOnABlockOrChipOpensItsDetailAndBackReturnsToTheSameWeek() =
        cal {
            task("a", d(8), LocalTime(9, 0), 60)
            task("mail", d(8))
            week()
            tap(CalendarTags.CAL_NEXT)
            awaitTag(CalendarTags.block("a", d(8)))
            val title = title()

            ui.onNodeWithTag(CalendarTags.block("a", d(8))).performMouseInput { click() }
            awaitTag(UiTags.BACK)
            tap(UiTags.BACK)
            awaitTag(CalendarTags.block("a", d(8)))
            assertEquals(title, title())

            ui.onNodeWithTag(CalendarTags.allDayChip("mail", d(8))).performTouchInput { click() }
            awaitTag(UiTags.BACK)
            tap(UiTags.BACK)
            awaitTag(CalendarTags.allDayChip("mail", d(8)))
            assertEquals(title, title())
        }

    /** Windows: a click is rarely perfectly still. */
    @Test
    fun aMouseClickThatJittersByOnePixelStillOpensTheBlock() =
        cal {
            task("a", NOW, LocalTime(9, 0), 60)
            week(CalendarTags.block("a", NOW))
            ui.onNodeWithTag(CalendarTags.WEEK_GRID).performMouseInput {
                moveTo(at(NOW, 9, 20))
                press()
                moveBy(Offset(1f, 0f))
                release()
            }
            ui.waitForIdle()
            assertTrue(exists(UiTags.BACK), "one pixel of mouse movement swallowed the click on a block")
        }

    // ------------------------------------------------------------------ the finger-drag then mouse-click note
    // Mixing the two (finger gesture, then mouse click) also sends the click through the dialog after a plain finger tap
    // on the grid, so it is the test scene and not the drag code; see handoffs/T-016-test.md.

    private fun dragThenClick(
        fingerDrag: Boolean,
        fingerClick: Boolean,
    ) = cal {
        week()
        if (fingerDrag) touchDrag(at(NOW, 9), at(NOW, 10)) else mouseDrag(at(NOW, 9), at(NOW, 10))
        awaitTag(UiTags.TITLE_FIELD)
        ui.onNodeWithTag(UiTags.TITLE_FIELD).performTextInput("x")
        val save = ui.onNodeWithTag(UiTags.SAVE)
        if (fingerClick) save.performTouchInput { click() } else save.performMouseInput { click() }
        ui.waitForIdle()
        val start = if (exists(UiTags.START_FIELD)) text(UiTags.START_FIELD) else "-"
        println(
            "fingerDrag=$fingerDrag fingerClick=$fingerClick saved=${items().size} dialogOpen=${exists(UiTags.TITLE_FIELD)} start=$start",
        )
        assertEquals(1, items().size, "the click did not reach Save (start field now $start)")
        assertTrue(!exists(UiTags.TITLE_FIELD), "after Save a second quick add opened from the grid underneath, at $start")
    }

    @Test
    fun mouseClickOnSaveAfterAMouseDrag() = dragThenClick(fingerDrag = false, fingerClick = false)

    @Test
    fun fingerTapOnSaveAfterAFingerDrag() = dragThenClick(fingerDrag = true, fingerClick = true)

    // ------------------------------------------------------------------ keyboard, switch, restore

    @Test
    fun keysStepTheDateInAllViewsAndStayOutOfTheTextFields() =
        cal(420, 900) {
            calendar(CalendarView.MONTH)
            awaitTag(CalendarTags.monthCell(NOW))
            key(Key.DirectionDown)
            key(Key.DirectionDown)
            assertEquals("January 2027", title())
            key(Key.T)
            assertEquals("December 2026", title())
            // after a dialog has been open and closed the keys still work
            tap(CalendarTags.monthAdd(NOW))
            awaitTag(UiTags.TITLE_FIELD)
            ui.onNodeWithTag(UiTags.TITLE_FIELD).performTextInput("x")
            ui.onNodeWithTag(UiTags.TITLE_FIELD).performKeyInput {
                pressKey(Key.DirectionDown)
                pressKey(Key.DirectionDown)
                pressKey(Key.T)
            }
            ui.waitForIdle()
            assertEquals("December 2026", title(), "a key in the title field moved the calendar")
            cancelDialog()
            key(Key.DirectionDown)
            key(Key.DirectionDown)
            assertEquals("January 2027", title())
            // and after the arrows of the title bar were clicked
            tap(CalendarTags.CAL_PREV)
            key(Key.DirectionUp)
            key(Key.T)
            assertEquals("December 2026", title())
            tap(CalendarTags.calendarView(CalendarView.WEEK.name))
            awaitTag(CalendarTags.WEEK_GRID)
            key(Key.DirectionDown)
            awaitTag(CalendarTags.weekHeader(d(7)))
            tap(CalendarTags.calendarView(CalendarView.DAY.name))
            key(Key.T)
            await(hasTestTag(UiTags.DAY_TITLE) and hasText("Today"))
            key(Key.DirectionRight)
            await(hasTestTag(UiTags.DAY_TITLE) and hasText("Tomorrow"))
        }

    @Test
    fun theListKeepsItsOwnDayWhileTheCalendarBrowses() =
        cal(420, 900) {
            awaitTag(UiTags.DAY_NEXT)
            tap(UiTags.DAY_NEXT)
            await(hasTestTag(UiTags.DAY_TITLE) and hasText("Tomorrow"))
            calendar(CalendarView.DAY)
            await(hasTestTag(UiTags.DAY_TITLE) and hasText("Tomorrow"))
            tap(UiTags.DAY_NEXT)
            tap(UiTags.DAY_NEXT)
            tap(CalendarTags.MODE_LIST)
            await(hasTestTag(UiTags.DAY_TITLE) and hasText("Tomorrow"))
        }

    @Test
    fun savedStateRestoresTheModeViewAndSelectedDay() =
        cal(420, 900) {
            week()
            tap(CalendarTags.CAL_NEXT)
            tap(CalendarTags.CAL_NEXT)
            awaitTag(CalendarTags.weekHeader(d(14)))
            val title = title()

            saveAndRestore()

            awaitTag(CalendarTags.weekHeader(d(14)))
            assertEquals(title, title())

            tap(CalendarTags.calendarView(CalendarView.MONTH.name))
            tap(CalendarTags.monthCell(d(15)))
            awaitTag(UiTags.DAY_TITLE)
            saveAndRestore()
            awaitTag(UiTags.DAY_TITLE)
            awaitTag(CalendarTags.calendarView(CalendarView.DAY.name))
        }

    // ------------------------------------------------------------------ rotation

    /** A 780 x 360 dp phone on its side, with the whole window to itself (a real one also loses the status bar). */
    @Test
    fun inLandscapeTheWeekStillShowsAtLeastAnHourOfTheTimeGrid() =
        cal(780, 360) {
            task("a", NOW, LocalTime(9, 0), 60)
            task("mail", NOW)
            week(CalendarTags.allDayChip("mail", NOW))
            val grid = if (exists(CalendarTags.WEEK_GRID)) bounds(CalendarTags.WEEK_GRID).height else 0f
            println("landscape 780x360: $grid dp of the time grid are visible")
            assertTrue(grid >= 96f, "only $grid dp of the time grid are visible in landscape (an hour is 96 dp)")
        }

    /** Round 2: other phones on their side, with a finger: everything is in reach and a drag still works. */
    @Test
    fun otherLandscapeSizesKeepTargetsAndDragging() {
        listOf(Triple(640 to 360, 1f, false), Triple(915 to 412, 1f, true), Triple(560 to 336, 1f, false), Triple(640 to 336, 2f, true))
            .forEach { (size, font, dark) ->
                cal(size.first, size.second, font, dark) {
                    task("a", NOW, LocalTime(7, 0), 60)
                    task("mail", NOW)
                    week(CalendarTags.allDayChip("mail", NOW))
                    val grid = bounds(CalendarTags.WEEK_GRID)
                    val rowHeight =
                        ui
                            .onNodeWithTag(CalendarTags.WEEK_GRID)
                            .fetchSemanticsNode()
                            .boundsInRoot.height
                    println("landscape ${size.first}x${size.second} at ${font}x: $rowHeight dp of the grid show")
                    assertTrue(grid.height >= 48f, "$size $font: only ${grid.height} dp of the grid show")
                    listOf(
                        CalendarTags.MODE_LIST,
                        CalendarTags.MODE_CALENDAR,
                        CalendarTags.calendarView("MONTH"),
                        CalendarTags.calendarView("WEEK"),
                        CalendarTags.calendarView("DAY"),
                        CalendarTags.CAL_PREV,
                        CalendarTags.CAL_NEXT,
                        CalendarTags.CAL_TODAY,
                        CalendarTags.weekHeader(NOW),
                        CalendarTags.allDayChip("mail", NOW),
                        UiTags.FAB,
                    ).forEach { tag ->
                        val node = ui.onNodeWithTag(tag).fetchSemanticsNode()
                        val touch = node.touchBoundsInRoot
                        assertTrue(touch.width >= 48f && touch.height >= 48f, "$size $font: $tag is ${touch.size}")
                        assertTrue(
                            touch.left >= -1f && touch.right <= size.first + 1f && touch.top >= -1f && touch.bottom <= size.second + 1f,
                            "$size $font: $tag is off screen at $touch",
                        )
                    }
                    // the grid opens at 07:00 (injection is relative to what is visible): a finger picks the block up there
                    val x = at(NOW, 0).x
                    touchDrag(Offset(x, 4f), Offset(x, 28f))
                    until("moved") { line("a", NOW)!!.plannedStart!! > LocalTime(7, 0) }
                    println("landscape ${size.first}x${size.second}: 07:00 dragged to ${line("a", NOW)!!.plannedStart}")
                    tap(CalendarTags.calendarView(CalendarView.MONTH.name))
                    awaitTag(CalendarTags.monthCell(NOW))
                    tap(CalendarTags.calendarView(CalendarView.DAY.name))
                    awaitTag(CalendarTags.allDayChip("mail", NOW))
                    awaitNoTag(CalendarTags.weekHeader(NOW))
                    tap(CalendarTags.MODE_LIST)
                    awaitTag(RowTags.row("mail"))
                }
            }
    }

    /** Round 2: a "+1 day" line keeps its time when it goes sideways, and a drag down on it writes nothing. */
    @Test
    fun aPlusOneDayLineKeepsItsTimeSidewaysAndIsNotRewrittenByADragDown() =
        cal {
            task("x", NOW, LocalTime(23, 0), 60)
            task("late", NOW, LocalTime(23, 0), 30)
            data { planning.timeline.setCascade(NOW, false) }
            week(CalendarTags.block("late", NOW))
            val before = files()

            touchDrag(at(NOW, 24, 10), at(NOW, 25, 40))
            mouseDrag(at(NOW, 24, 10), at(NOW, 25, 40))
            Thread.sleep(500)
            ui.waitForIdle()
            assertEquals(before, files())

            // to the next day, with the hand slipping 20 minutes down
            mouseDrag(at(NOW, 24, 10), at(d(1), 24, 30))
            until("moved") { line("late", d(1)) != null }
            val arrived = line("late", d(1))!!
            assertEquals(LocalTime(0, 0) to 1, arrived.plannedStart to arrived.startDayOffset)
        }

    // ------------------------------------------------------------------ load

    @Test
    fun monthAndWeekStayQuickWithThousandsOfRows() =
        cal(420, 900) {
            data {
                repeat(40) { i ->
                    val id = "habit$i"
                    planner.items.create(Item(id, ItemKind.HABIT, id, sortKey = id))
                    planner.schedules.create(Schedule("s$id", id, Recurrence.EveryNDays(7, d(i % 7)), d(-400)))
                }
                planner.writer.write { w ->
                    repeat(4_000) { i ->
                        val id = "t$i"
                        w.items.create(Item(id, ItemKind.TASK, id, sortKey = id))
                        w.occurrences.create(Occurrence(id, d(-(i % 800) + 20), plannedStart = LocalTime(i % 24, 0), plannedMinutes = 30))
                    }
                }
            }
            val month = d(-23) to d(18)
            var rows = 0
            val times =
                List(5) {
                    val start = System.nanoTime()
                    rows = data { planning.calendar.range(month.first, month.second) }.days.sumOf { it.lines.size }
                    (System.nanoTime() - start) / 1_000_000
                }
            val start = System.nanoTime()
            calendar(CalendarView.MONTH)
            awaitTag(CalendarTags.monthCell(NOW))
            tap(CalendarTags.calendarView(CalendarView.WEEK.name))
            awaitTag(CalendarTags.WEEK_GRID)
            tap(CalendarTags.CAL_PREV)
            tap(CalendarTags.calendarView(CalendarView.MONTH.name))
            awaitTag(CalendarTags.monthCell(NOW))
            val ui = (System.nanoTime() - start) / 1_000_000
            println("4040 items: a month of $rows lines loads in $times ms; month, week, previous week, month on screen in $ui ms")
            assertTrue(times.min() < 1_000, "month load $times ms")
        }
}
