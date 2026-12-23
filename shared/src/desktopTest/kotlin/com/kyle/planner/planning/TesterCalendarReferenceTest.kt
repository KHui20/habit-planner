@file:Suppress("CyclomaticComplexMethod")

package com.kyle.planner.planning

import app.cash.sqldelight.db.QueryResult
import com.kyle.planner.data.TestClock
import com.kyle.planner.data.TestPlanner
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Project
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.Schedule
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import java.time.LocalDate as JDate
import java.time.LocalTime as JTime

private data class RItem(
    val id: String,
    val parent: String?,
    val archived: Boolean,
    val start: String?,
    val sortKey: String,
)

private data class RSchedule(
    val item: String,
    val rule: String,
    val start: JDate,
    val end: JDate?,
)

private data class ROcc(
    val item: String,
    val date: JDate,
    val status: String,
    val start: String?,
    val offset: Int,
    val sortKey: String,
)

private data class RLine(
    val item: String,
    val status: String,
    val start: String?,
    val offset: Int,
    val sortKey: String,
    val quota: Boolean,
)

/** An independent reading of the raw rows: no planning code is used to decide what a day shows. */
private class Reference(
    val t: TestPlanner,
) {
    private fun select(
        sql: String,
        columns: Int,
    ): List<List<String?>> =
        t.driver
            .executeQuery(null, sql, { cursor ->
                val rows = mutableListOf<List<String?>>()
                while (cursor.next().value) rows += (0 until columns).map { cursor.getString(it) }
                QueryResult.Value(rows.toList())
            }, 0)
            .value

    val items =
        select("SELECT id, parent_id, archived, default_start_time, sort_key FROM item WHERE deleted = 0", 5)
            .map { RItem(it[0]!!, it[1], it[2] != "0", it[3], it[4]!!) }
            .associateBy { it.id }
    private val schedules =
        select("SELECT item_id, rule, start_date, end_date FROM schedule WHERE deleted = 0 ORDER BY item_id, start_date", 4)
            .map { RSchedule(it[0]!!, it[1]!!, JDate.parse(it[2]!!), it[3]?.let(JDate::parse)) }
            .groupBy { it.item }
    private val occurrences =
        select(
            "SELECT item_id, date, status, planned_start, start_day_offset, sort_key FROM occurrence WHERE deleted = 0",
            6,
        ).map { ROcc(it[0]!!, JDate.parse(it[1]!!), it[2]!!, it[3], it[4]!!.toInt(), it[5]!!) }
            .groupBy { it.date }
    val dayStart: JTime = JTime.parse(select("SELECT day_start FROM settings", 1).firstOrNull()?.get(0) ?: "00:00")
    private val zoneId = select("SELECT time_zone FROM settings", 1).firstOrNull()?.get(0)

    fun today(device: String): JDate {
        val zone = ZoneId.of(zoneId ?: device)
        val now = java.time.Instant.ofEpochMilli(t.clock.nowMs)
        val date = now.atZone(zone).toLocalDate()
        val start = ZonedDateTime.of(date, dayStart, zone).toInstant()
        return if (now.isBefore(start)) date.minusDays(1) else date
    }

    private fun matches(
        s: RSchedule,
        d: JDate,
    ): Boolean {
        if (d.isBefore(s.start) || (s.end != null && d.isAfter(s.end))) return false
        val rule = Json.parseToJsonElement(s.rule).jsonObject
        return when (rule.getValue("type").jsonPrimitive.content) {
            "daily", "timesPerWeek" -> true
            "weekdays" -> (rule.getValue("days") as JsonArray).any { it.jsonPrimitive.content.toInt() == d.dayOfWeek.value }
            "everyNDays" -> {
                val anchor = JDate.parse(rule.getValue("anchor").jsonPrimitive.content)
                Math.floorMod(
                    ChronoUnit.DAYS.between(anchor, d),
                    rule
                        .getValue("n")
                        .jsonPrimitive.content
                        .toLong(),
                ) == 0L
            }
            else -> error("unknown rule ${s.rule}")
        }
    }

    private fun isQuota(s: RSchedule) =
        Json
            .parseToJsonElement(s.rule)
            .jsonObject
            .getValue("type")
            .jsonPrimitive.content == "timesPerWeek"

    fun lines(d: JDate): List<RLine> {
        val stored = occurrences[d].orEmpty().filter { it.item in items }.associateBy { it.item }
        val scheduled =
            items.values
                .filter { !it.archived }
                .mapNotNull { item -> schedules[item.id]?.firstOrNull { matches(it, d) }?.let { item to it } }
        val out =
            scheduled.map { (item, s) ->
                val o = stored[item.id]
                if (o != null) {
                    RLine(item.id, o.status, o.start, o.offset, o.sortKey.ifEmpty { item.sortKey }, isQuota(s))
                } else {
                    RLine(item.id, "OPEN", item.start, 0, item.sortKey, isQuota(s))
                }
            }
        val ids = scheduled.mapTo(HashSet()) { it.first.id }
        val extra =
            stored.values.filter { it.item !in ids }.map {
                RLine(it.item, it.status, it.start, it.offset, it.sortKey.ifEmpty { items.getValue(it.item).sortKey }, false)
            }
        return (out + extra).filter { it.status != "MOVED" }
    }

    private fun minute(l: RLine): Int {
        val time = JTime.parse(l.start!!)
        val m = Math.floorMod(time.toSecondOfDay() / 60 - dayStart.toSecondOfDay() / 60, 1440)
        return m + l.offset * 1440
    }

    fun timed(d: JDate): List<String> =
        lines(d)
            .filter { it.start != null }
            .sortedWith(compareBy<RLine>({ minute(it) }, { it.sortKey }, { it.item }))
            .map { "${it.item}:${it.status}:${it.start}:${it.offset}" }

    fun untimed(d: JDate): List<String> =
        lines(d)
            .filter { it.start == null }
            .sortedWith(compareBy<RLine>({ it.sortKey }, { it.item }))
            .map { "${it.item}:${it.status}" }

    fun dot(
        d: JDate,
        today: JDate,
    ): DayDot {
        val lines = lines(d)
        if (d.isBefore(today)) {
            val judged = lines.filter { !it.quota && items.getValue(it.item).parent.let { p -> p == null || p !in items } }
            val done = judged.count { it.status == "DONE" }
            val missed = judged.count { it.status == "OPEN" }
            return when {
                done == 0 && missed == 0 -> DayDot.NONE
                missed == 0 -> DayDot.ALL_DONE
                done == 0 -> DayDot.NONE_DONE
                else -> DayDot.SOME_DONE
            }
        }
        val load = lines.count { it.status != "SKIPPED" }
        return when {
            load == 0 -> DayDot.NONE
            load <= 2 -> DayDot.LIGHT
            load <= 5 -> DayDot.MEDIUM
            else -> DayDot.HEAVY
        }
    }
}

private fun JDate.k() = LocalDate.parse(toString())

private val ZONES = listOf("UTC", "America/New_York", "Europe/London", "Australia/Lord_Howe", "America/Santiago", "Asia/Kolkata")

/** Year boundary and the DST months of both hemispheres. */
private val CENTRES = listOf("2026-12-31", "2027-03-14", "2027-03-28", "2027-04-04", "2027-09-05", "2027-10-31", "2027-11-07", "2028-02-29")

private fun JDate.atZoneMillis(
    time: JTime,
    zone: String,
) = ZonedDateTime.of(this, time, ZoneId.of(zone)).toInstant().toEpochMilli()

/** A random history made through the app's own services. */
private class World(
    val seed: Int,
) {
    val random = Random(seed)
    val zone = ZONES[random.nextInt(ZONES.size)]
    val centre: JDate = JDate.parse(CENTRES[seed % CENTRES.size])
    val clock = TestClock(centre.atZoneMillis(JTime.of(12, 0), zone))
    val t = TestPlanner("cal$seed", clock)
    val planning = Planning(t.planner)
    private val projects = mutableListOf<String>()
    private val items = mutableListOf<String>()
    private val kinds = mutableMapOf<Int, Int>()
    var refused = 0

    private fun date(): LocalDate = centre.plusDays(random.nextLong(-25, 26)).k()

    private fun time(): LocalTime? =
        when (random.nextInt(8)) {
            0, 1 -> null
            2 -> LocalTime(23, listOf(0, 15, 30, 45)[random.nextInt(4)])
            3 -> LocalTime(random.nextInt(0, 3), listOf(0, 30)[random.nextInt(2)])
            else -> LocalTime(random.nextInt(24), random.nextInt(60))
        }

    private fun minutes(): Int? = if (random.nextInt(5) == 0) null else listOf(1, 15, 30, 60, 90, 600, 1440)[random.nextInt(7)]

    private fun rule(start: JDate): Recurrence =
        when (random.nextInt(4)) {
            0 -> Recurrence.Daily
            1 ->
                Recurrence.Weekdays(
                    DayOfWeek.entries
                        .shuffled(random)
                        .take(random.nextInt(1, 4))
                        .toSet(),
                )
            2 -> Recurrence.EveryNDays(random.nextInt(1, 10), start.plusDays(random.nextLong(-20, 21)).k())
            else -> Recurrence.TimesPerWeek(random.nextInt(1, 8))
        }

    suspend fun build() {
        t.planner.settings.update {
            it.copy(
                dayStart = listOf(LocalTime(0, 0), LocalTime(2, 0), LocalTime(2, 30), LocalTime(4, 0))[random.nextInt(4)],
                timeZoneId = zone,
                cascadeDefault = random.nextBoolean(),
            )
        }
        repeat(2) { p ->
            t.planner.projects.create(Project("p$seed-$p", "P$p", sortKey = "$p"))
            projects += "p$seed-$p"
        }
        repeat(random.nextInt(8, 16)) { i ->
            val id = "i${seed}_$i"
            val parent = if (items.isNotEmpty() && random.nextInt(5) == 0) items[random.nextInt(items.size)] else null
            val recurring = random.nextInt(3) != 0
            t.planner.items.create(
                Item(
                    id,
                    if (recurring && random.nextBoolean()) ItemKind.HABIT else ItemKind.TASK,
                    "item $i",
                    parentId = parent,
                    projectId = if (random.nextInt(3) == 0) projects[random.nextInt(2)] else null,
                    defaultStartTime = if (recurring) time() else null,
                    defaultMinutes = if (recurring) minutes() else null,
                    sortKey = "k${random.nextInt(100)}",
                ),
            )
            items += id
            if (recurring) {
                repeat(if (random.nextInt(5) == 0) 2 else 1) { n ->
                    val start = centre.plusDays(random.nextLong(-40, 15))
                    val end = if (random.nextInt(3) == 0) start.plusDays(random.nextLong(0, 30)) else null
                    t.planner.schedules.create(Schedule("s$id-$n", id, rule(start), start.k(), end?.k()))
                }
            }
        }
    }

    private suspend fun anyLine(): Pair<String, LocalDate>? {
        repeat(10) {
            val d = date()
            val lines = planning.days.day(d).lines
            if (lines.isNotEmpty()) return lines[random.nextInt(lines.size)].item.id to d
        }
        return null
    }

    suspend fun step() {
        val op = random.nextInt(14)
        kinds[op] = (kinds[op] ?: 0) + 1
        try {
            apply(op)
        } catch (_: IllegalStateException) {
            refused++
        } catch (_: IllegalArgumentException) {
            refused++
        }
    }

    private suspend fun apply(op: Int) {
        val id = items[random.nextInt(items.size)]
        when (op) {
            0, 1 -> planning.backlog.addToDay(id, date(), time(), minutes())
            2 -> anyLine()?.let { (i, d) -> planning.days.setStatus(i, d, OccurrenceStatus.DONE) }
            3 -> anyLine()?.let { (i, d) -> planning.days.setStatus(i, d, OccurrenceStatus.SKIPPED) }
            4 -> anyLine()?.let { (i, d) -> planning.calendar.drop(i, d, date(), time(), minutes()) }
            5 -> anyLine()?.let { (i, d) -> planning.days.moveToDate(i, d, date()) }
            6 -> anyLine()?.let { (i, d) -> planning.backlog.removeFromDay(i, d) }
            7 -> anyLine()?.let { (i, d) -> planning.timeline.setTimeFrame(i, d, time(), minutes()) }
            8 -> anyLine()?.let { (i, d) -> planning.calendar.drop(i, d, d, time(), minutes()) }
            9 -> planning.timeline.setCascade(date(), random.nextBoolean())
            10 -> if (random.nextInt(4) == 0) t.planner.items.delete(id)
            11 -> if (random.nextInt(4) == 0) t.planner.items.update(id) { it.copy(archived = !it.archived) }
            12 -> if (random.nextInt(4) == 0) t.planner.projects.delete(projects[random.nextInt(projects.size)])
            else -> clock.nowMs += random.nextLong(-86_400_000L * 3, 86_400_000L * 3)
        }
    }
}

class TesterCalendarReferenceTest {
    private fun check(
        world: World,
        from: JDate,
        days: Int,
        where: String,
    ): Int =
        runBlocking {
            val ref = Reference(world.t)
            val today = ref.today("UTC")
            val to = from.plusDays(days - 1L)
            val range = world.planning.calendar.range(from.k(), to.k())
            assertEquals(today.k(), range.today, "$where today")
            assertEquals(days, range.days.size, where)
            var shown = 0
            range.days.forEachIndexed { i, day ->
                val d = from.plusDays(i.toLong())
                assertEquals(d.k(), day.date, where)
                val at = "$where $d today=$today"
                assertEquals(
                    ref.timed(d),
                    day.timed.map { "${it.item.id}:${it.status}:${it.occurrence.plannedStart}:${it.occurrence.startDayOffset}" },
                    "$at timed",
                )
                assertEquals(ref.untimed(d), day.untimed.map { "${it.item.id}:${it.status}" }, "$at untimed")
                assertEquals(ref.dot(d, today), day.dot, "$at dot")
                shown += day.lines.size
            }
            shown
        }

    @Test
    fun monthAndWeekRangesMatchAReadingOfTheRawRows() {
        var lines = 0
        var pushed = 0
        var moved = 0
        var refused = 0
        for (seed in 0 until 160) {
            val world = World(seed)
            runBlocking {
                world.build()
                repeat(90) { world.step() }
            }
            val month = world.centre.withDayOfMonth(1).let { it.minusDays(it.dayOfWeek.value - 1L) }
            lines += check(world, month, 42, "seed $seed month")
            lines += check(world, world.centre.minusDays(world.centre.dayOfWeek.value - 1L), 7, "seed $seed week")
            // and again when "today" is elsewhere, around the day start
            val zone = world.zone
            for (hour in listOf(1, 2, 3)) {
                world.clock.nowMs = world.centre.atZoneMillis(JTime.of(hour, 29), zone)
                check(world, month, 42, "seed $seed hour $hour")
            }
            val count: (String) -> Int = { sql ->
                world.t.driver
                    .executeQuery(null, sql, { c ->
                        c.next()
                        QueryResult.Value(c.getLong(0)!!.toInt())
                    }, 0)
                    .value
            }
            pushed += count("SELECT COUNT(*) FROM occurrence WHERE start_day_offset > 0 AND deleted = 0")
            moved += count("SELECT COUNT(*) FROM occurrence WHERE status = 'MOVED' AND deleted = 0")
            refused += world.refused
        }
        println("reference: $lines lines compared, $pushed '+1 day' rows, $moved moved rows, $refused refused operations")
        assertTrue(lines > 10_000 && pushed > 20 && moved > 100, "the random worlds are too thin")
    }

    @Test
    fun theMonthGridIsSixWeeksFromTheMondayOnOrBeforeTheFirst() {
        var d = JDate.of(2026, 1, 1)
        while (d.year < 2031) {
            val (from, to) =
                com.kyle.planner.ui.model.CalendarGrid
                    .monthRange(d.k())
            val first = d.withDayOfMonth(1)
            val expected = first.minusDays(first.dayOfWeek.value - 1L)
            assertEquals(expected.k(), from, "$d")
            assertEquals(expected.plusDays(41).k(), to, "$d")
            assertTrue(expected.plusDays(41) >= first.plusMonths(1).minusDays(1), "$d whole month")
            d = d.plusDays(1)
        }
    }

    @Test
    fun theObservedRangeFollowsEveryKindOfWrite() =
        runBlocking {
            var checked = 0
            for (seed in 0 until 12) {
                val world = World(seed)
                world.build()
                val from = world.centre.minusDays(20)
                val to = from.plusDays(41)
                val latest = MutableStateFlow<CalendarRange?>(null)
                val job =
                    launch(Dispatchers.Default, CoroutineStart.UNDISPATCHED) {
                        world.planning.calendar
                            .observe(from.k(), to.k())
                            .collect { latest.value = it }
                    }
                repeat(60) { step ->
                    world.step()
                    if (step == 30) {
                        world.t.planner.settings
                            .update { it.copy(dayStart = LocalTime(3, 0)) }
                    }
                    val fresh = world.planning.calendar.range(from.k(), to.k())
                    // a clock step alone is picked up by the 30 s rollover check, not at once
                    val seen =
                        withTimeoutOrNull(3_000) {
                            latest.first { it != null && it.days.map { d -> d.lines } == fresh.days.map { d -> d.lines } }
                        }
                    assertTrue(seen != null, "seed $seed step $step: the observed range is stale")
                    checked++
                }
                job.cancel()
            }
            println("observe: $checked writes followed")
        }
}
