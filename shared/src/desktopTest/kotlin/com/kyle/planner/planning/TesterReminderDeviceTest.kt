@file:Suppress(
    "MaxLineLength",
    "LongMethod",
    "CyclomaticComplexMethod",
    "MagicNumber",
    "ReturnCount",
    "ComplexCondition",
    "SwallowedException",
    "LoopWithTooManyJumpStatements",
)

package com.kyle.planner.planning

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.kyle.planner.data.Planner
import com.kyle.planner.data.TestClock
import com.kyle.planner.data.TrashRef
import com.kyle.planner.db.PlannerDatabase
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.Schedule
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toKotlinLocalDate
import kotlinx.datetime.toKotlinLocalTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/*
 * Tester (T-023): a simulated phone. The app is driven through its own services; after every change the alarms are
 * rescheduled, time passes, and whatever rings is compared with an oracle that reads the raw tables (SQL, java.time).
 */

private fun SqlDriver.table(
    sql: String,
    columns: Int,
): List<List<String?>> =
    executeQuery(null, sql, { c ->
        val rows = mutableListOf<List<String?>>()
        while (c.next().value) rows += List(columns) { c.getString(it) }
        QueryResult.Value(rows)
    }, 0).value

/** How often the oracle silenced a line for its quota (so that the histories are known to exercise D60). */
private var quotaSilenced = 0

/** What must ring according to the raw rows. */
private class RawOracle(
    private val driver: SqlDriver,
    private val deviceZone: ZoneId,
) {
    private val settings = driver.table("SELECT day_start, time_zone FROM settings", 2).firstOrNull()
    val dayStart: LocalTime = settings?.get(0)?.let(LocalTime::parse) ?: LocalTime.MIDNIGHT
    val zone: ZoneId = settings?.get(1)?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: deviceZone

    private val items =
        driver.table(
            "SELECT id, default_start_time, reminder_minutes_before, archived, title FROM item WHERE deleted = 0",
            5,
        )
    private val schedules =
        driver.table(
            "SELECT item_id, rule, start_date, end_date FROM schedule " +
                "WHERE deleted = 0 AND item_id IS NOT NULL AND start_date IS NOT NULL ORDER BY item_id, start_date, rowid",
            4,
        )
    private val lines =
        driver
            .table("SELECT item_id, date, status, planned_start, start_day_offset FROM occurrence WHERE deleted = 0", 5)
            .associateBy { it[0]!! to LocalDate.parse(it[1]!!) }

    private fun covers(
        row: List<String?>,
        date: LocalDate,
    ): Boolean {
        val start = LocalDate.parse(row[2]!!)
        val end = row[3]?.let(LocalDate::parse)
        if (date < start || (end != null && date > end)) return false
        val rule = Json.parseToJsonElement(row[1]!!).jsonObject
        return when (rule.getValue("type").jsonPrimitive.content) {
            "daily", "timesPerWeek" -> true
            "weekdays" -> date.dayOfWeek.value in rule.getValue("days").jsonArray.map { it.jsonPrimitive.int }
            else ->
                Math.floorMod(
                    ChronoUnit.DAYS.between(LocalDate.parse(rule.getValue("anchor").jsonPrimitive.content), date),
                    rule
                        .getValue("n")
                        .jsonPrimitive.int
                        .toLong(),
                ) ==
                    0L
        }
    }

    fun reminderAt(
        itemId: String,
        date: LocalDate,
    ): Instant? {
        val item = items.firstOrNull { it[0] == itemId } ?: return null
        val before = item[2]?.toLong() ?: return null
        if (item[3] == "1") return null
        val line = lines[itemId to date]
        val start: LocalTime
        var offset = 0
        if (line != null) {
            if (line[2] != "OPEN") return null
            start = line[3]?.let(LocalTime::parse) ?: return null
            offset = line[4]!!.toInt()
        } else {
            if (schedules.none { it[0] == itemId && covers(it, date) }) return null
            start = item[1]?.let(LocalTime::parse) ?: return null
        }
        if (quotaMet(itemId, date)) {
            quotaSilenced++
            return null
        }
        val day = date.plusDays((offset + if (start < dayStart) 1 else 0).toLong())
        return LocalDateTime
            .of(day, start)
            .atZone(zone)
            .toInstant()
            .minusSeconds(before * 60)
    }

    /** D60: a times-per-week line is quiet once its Monday-to-Sunday week holds the quota of ticks. */
    private fun quotaMet(
        itemId: String,
        date: LocalDate,
    ): Boolean {
        val row = schedules.firstOrNull { it[0] == itemId && covers(it, date) } ?: return false
        val rule = Json.parseToJsonElement(row[1]!!).jsonObject
        if (rule.getValue("type").jsonPrimitive.content != "timesPerWeek") return false
        val monday = date.minusDays(date.dayOfWeek.value - 1L)
        val ticks = (0L..6L).count { lines[itemId to monday.plusDays(it)]?.get(2) == "DONE" }
        return ticks >= rule.getValue("n").jsonPrimitive.int
    }

    /** Every (line, instant) with `after < instant <= until`. */
    fun ringing(
        after: Instant,
        until: Instant,
    ): List<String> {
        val out = mutableListOf<String>()
        var date = after.atZone(zone).toLocalDate().minusDays(30)
        val last = until.atZone(zone).toLocalDate().plusDays(3)
        while (date <= last) {
            for (item in items) {
                val at = reminderAt(item[0]!!, date)
                if (at != null && at > after && at <= until) out += "${item[0]}:$date@$at"
            }
            date = date.plusDays(1)
        }
        return out.sorted()
    }
}

private class Phone :
    AlarmPort,
    ReminderRegistry,
    ShownReminders {
    /** The notifications on screen; nobody swipes them away here. */
    val shown = linkedSetOf<String>()

    override fun keys() = shown.toList()

    override fun dismiss(key: String) {
        shown.remove(key)
    }

    val pending = mutableMapOf<String, Reminder>()
    var topUpAt: kotlin.time.Instant? = null
    var remembered = emptyList<Reminder>()

    override fun set(reminder: Reminder) {
        pending[reminder.key] = reminder
    }

    override fun cancel(key: String) {
        pending.remove(key)
    }

    override fun setTopUp(at: kotlin.time.Instant) {
        topUpAt = at
    }

    override fun cancelTopUp() {
        topUpAt = null
    }

    override fun load() = remembered

    override fun save(reminders: List<Reminder>) {
        remembered = reminders.mapNotNull { Reminder.decodeOrNull(it.encode()) }
    }
}

private class Device(
    start: String,
) {
    val clock = TestClock(Instant.parse(start).toEpochMilli())
    var deviceZone: ZoneId = ZoneId.of("UTC")
    val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { PlannerDatabase.Schema.create(it) }
    private var next = 0
    val planner =
        Planner(
            driver = driver,
            clock = clock,
            timeZones = { TimeZone.of(deviceZone.id) },
            ids = { "x-%05d".format(++next) },
            deviceIds = { "phone" },
            context = EmptyCoroutineContext,
        )
    val planning = Planning(planner)
    val phone = Phone()

    fun now(): Instant = Instant.ofEpochMilli(clock.nowMs)

    fun oracle() = RawOracle(driver, deviceZone)

    suspend fun reschedule() = planning.reminders.reschedule(phone, phone)

    /** Lets time pass to [target], delivering every alarm as it comes due, exactly on time. */
    suspend fun passTo(target: Instant): List<String> {
        val rung = mutableListOf<String>()
        var guard = 0
        while (true) {
            check(++guard < 20_000) { "the alarms never settle" }
            val line = phone.pending.values.minByOrNull { it.fireAt }
            val top = phone.topUpAt
            val next = listOfNotNull(line?.fireAt, top).minOrNull() ?: break
            if (next.toEpochMilliseconds() > target.toEpochMilli()) break
            assertTrue(next.toEpochMilliseconds() >= clock.nowMs, "an alarm was set in the past: $next at ${now()}")
            clock.nowMs = next.toEpochMilliseconds()
            if (line != null && line.fireAt == next) {
                phone.pending.remove(line.key)
                planning.reminders.notice(line.itemId, line.date, line.fireAt)?.let {
                    rung += "${line.key}@${Instant.ofEpochMilli(line.fireAt.toEpochMilliseconds())}"
                    phone.shown += line.key
                }
            } else {
                phone.topUpAt = null
            }
            reschedule()
            val showing = phone.shown.toList()
            planning.reminders.dismissOutdated(phone)
            assertEquals(showing, phone.shown.toList(), "a notification left the screen although nothing was changed")
        }
        clock.nowMs = target.toEpochMilli()
        return rung.sorted()
    }

    /**
     * D61: a notification stays exactly while its line is still an open line of that day, as the day screen lists it.
     * Returns how many were removed.
     */
    suspend fun checkShown(what: String): Int {
        val before = phone.shown.toList()
        val expected =
            before.filter { key ->
                val date = kotlinx.datetime.LocalDate.parse(key.substringAfter(':'))
                planning.days
                    .day(date)
                    .lines
                    .any { it.item.id == key.substringBefore(':') && it.status == OccurrenceStatus.OPEN }
            }
        planning.reminders.dismissOutdated(phone)
        assertEquals(expected, phone.shown.toList(), "notifications after $what at ${now()}, were $before")
        return before.size - expected.size
    }

    /** The invariant after a reschedule: what is pending in the future is exactly what the rows say (capped, 30 days). */
    fun checkPending(what: String) {
        val oracle = oracle()
        val now = now()
        val today =
            if (now >=
                LocalDateTime.of(now.atZone(oracle.zone).toLocalDate(), oracle.dayStart).atZone(oracle.zone).toInstant()
            ) {
                now.atZone(oracle.zone).toLocalDate()
            } else {
                now.atZone(oracle.zone).toLocalDate().minusDays(1)
            }
        val expected =
            oracle
                .ringing(now, now.plus(40, ChronoUnit.DAYS))
                .filter { LocalDate.parse(it.substringAfter(':').substringBefore('@')) <= today.plusDays(30) }
                .sortedWith(compareBy({ Instant.parse(it.substringAfter('@')) }, { it.substringBefore('@') }))
                .take(100)
                .sorted()
        val actual =
            phone.pending.values
                .filter { it.fireAt.toEpochMilliseconds() > clock.nowMs }
                .map { "${it.key}@${Instant.ofEpochMilli(it.fireAt.toEpochMilliseconds())}" }
                .sorted()
        assertEquals(expected, actual, "pending alarms after $what at $now zone ${oracle.zone} day start ${oracle.dayStart}")
        // nothing overdue and no longer standing may linger
        phone.pending.values.filter { it.fireAt.toEpochMilliseconds() <= clock.nowMs }.forEach {
            val at = oracle.reminderAt(it.itemId, LocalDate.parse(it.date.toString()))
            assertEquals(at, Instant.ofEpochMilli(it.fireAt.toEpochMilliseconds()), "stale due alarm ${it.key} after $what")
        }
    }
}

private val DEVICE_ZONES = listOf("UTC", "Europe/London", "America/New_York", "Australia/Lord_Howe", "America/Santiago", "Asia/Kathmandu")

class TesterReminderDeviceTest {
    private suspend fun Device.lines(
        from: kotlinx.datetime.LocalDate,
        random: Random,
    ): Pair<String, kotlinx.datetime.LocalDate>? {
        val date = kotlinx.datetime.LocalDate.fromEpochDays(from.toEpochDays() + random.nextInt(-2, 6))
        val lines = planning.days.day(date).lines
        return if (lines.isEmpty()) null else lines[random.nextInt(lines.size)].item.id to date
    }

    private fun Random.clockTime() =
        if (nextInt(3) ==
            0
        ) {
            LocalTime.of(nextInt(4), nextInt(12) * 5)
        } else {
            LocalTime.of(nextInt(24), nextInt(12) * 5)
        }

    private fun Random.minutesBefore(): Int? = listOf(null, 0, 0, 5, 10, 60, 720, 1440)[nextInt(8)]

    private suspend fun Device.change(
        random: Random,
        counts: MutableMap<String, Int>,
    ): String {
        val today = planner.today()
        val items =
            driver
                .table("SELECT id FROM item WHERE deleted = 0", 1)
                .map { it[0]!! }

        fun anyItem() = items[random.nextInt(items.size)]
        val kind = if (items.size < 3) 0 else random.nextInt(22)
        val name: String
        when (kind) {
            0, 1 -> {
                name = "create"
                val id = planner.ids.newId()
                val start = if (random.nextInt(4) == 0) null else random.clockTime().toKotlinLocalTime()
                planner.items.create(
                    Item(
                        id,
                        if (random.nextBoolean()) ItemKind.TASK else ItemKind.HABIT,
                        "t$id",
                        sortKey = id,
                        defaultStartTime = start,
                        defaultMinutes = 30,
                        reminderMinutesBefore = random.minutesBefore(),
                    ),
                )
                if (random.nextBoolean()) {
                    val rule =
                        when (random.nextInt(5)) {
                            3, 4 -> Recurrence.TimesPerWeek(1 + random.nextInt(2))
                            0 -> Recurrence.Daily
                            1 -> Recurrence.Weekdays(setOf(DayOfWeek(1 + random.nextInt(7)), DayOfWeek(1 + random.nextInt(7))))
                            else -> Recurrence.EveryNDays(1 + random.nextInt(4), today)
                        }
                    planner.schedules.create(Schedule(planner.ids.newId(), id, rule, today))
                }
            }
            2, 3 -> {
                name = "addToDay"
                val date =
                    java.time.LocalDate
                        .parse(today.toString())
                        .plusDays(random.nextInt(0, 6).toLong())
                        .toKotlinLocalDate()
                planning.backlog.addToDay(
                    anyItem(),
                    date,
                    if (random.nextInt(5) ==
                        0
                    ) {
                        null
                    } else {
                        random.clockTime().toKotlinLocalTime()
                    },
                    5 + random.nextInt(300),
                )
            }
            4, 5 -> {
                name = "status"
                val (id, date) = lines(today, random) ?: return "none"
                planning.days.setStatus(
                    id,
                    date,
                    listOf(OccurrenceStatus.DONE, OccurrenceStatus.OPEN, OccurrenceStatus.SKIPPED)[random.nextInt(3)],
                )
            }
            6, 7 -> {
                name = "move"
                val (id, date) = lines(today, random) ?: return "none"
                planning.days.moveToDate(
                    id,
                    date,
                    java.time.LocalDate
                        .parse(date.toString())
                        .plusDays(random.nextInt(-2, 4).toLong())
                        .toKotlinLocalDate(),
                )
            }
            8 -> {
                name = "undoMove"
                val moved = driver.table("SELECT item_id, date FROM occurrence WHERE status = 'MOVED' AND deleted = 0", 2)
                if (moved.isEmpty()) return "none"
                val row = moved[random.nextInt(moved.size)]
                planning.days.undoMove(row[0]!!, kotlinx.datetime.LocalDate.parse(row[1]!!))
            }
            9 -> {
                name = "retime"
                val (id, date) = lines(today, random) ?: return "none"
                planning.timeline.setTimeFrame(
                    id,
                    date,
                    if (random.nextInt(5) ==
                        0
                    ) {
                        null
                    } else {
                        random.clockTime().toKotlinLocalTime()
                    },
                    5 + random.nextInt(400),
                )
            }
            10 -> {
                name = "resize"
                val (id, date) = lines(today, random) ?: return "none"
                planning.timeline.resize(id, date, 5 + random.nextInt(600))
            }
            11 -> {
                name = "reorder"
                val (id, date) = lines(today, random) ?: return "none"
                planning.timeline.moveTo(id, date, random.nextInt(4))
            }
            12 -> {
                name = "reminder"
                val minutes = random.minutesBefore()
                planner.items.update(anyItem()) { it.copy(reminderMinutesBefore = minutes) }
            }
            13 -> {
                name = "defaultStart"
                val start = if (random.nextInt(4) == 0) null else random.clockTime().toKotlinLocalTime()
                planner.items.update(anyItem()) { it.copy(defaultStartTime = start) }
            }
            14 -> {
                name = "delete"
                planner.items.delete(anyItem())
            }
            15 -> {
                name = "restore"
                val gone = driver.table("SELECT id FROM item WHERE deleted = 1", 1)
                if (gone.isEmpty()) return "none"
                planner.trash.restore(TrashRef(gone[random.nextInt(gone.size)][0]!!, false))
            }
            16 -> {
                name = "remove"
                val (id, date) = lines(today, random) ?: return "none"
                planning.backlog.removeFromDay(id, date)
            }
            17 -> {
                name = "dayStart"
                val start = kotlinx.datetime.LocalTime(listOf(0, 1, 2, 4)[random.nextInt(4)], if (random.nextBoolean()) 0 else 30)
                planner.settings.update { it.copy(dayStart = start) }
            }
            18 -> {
                name = "zoneSetting"
                val zone = if (random.nextBoolean()) null else DEVICE_ZONES[random.nextInt(DEVICE_ZONES.size)]
                planner.settings.update { it.copy(timeZoneId = zone) }
            }
            19 -> {
                name = "deviceZone"
                deviceZone = ZoneId.of(DEVICE_ZONES[random.nextInt(DEVICE_ZONES.size)])
            }
            20 -> {
                name = "copyDay"
                val (_, date) = lines(today, random) ?: return "none"
                planning.copy.copyDay(
                    date,
                    java.time.LocalDate
                        .parse(date.toString())
                        .plusDays(random.nextInt(1, 4).toLong())
                        .toKotlinLocalDate(),
                )
            }
            else -> {
                name = "cascade"
                planning.timeline.setCascade(today, random.nextBoolean())
            }
        }
        counts.merge(name, 1, Int::plus)
        return name
    }

    @Test
    fun whateverIsDoneTheRightAlarmsArePendingAndEveryDueReminderRingsOnce() {
        val counts = mutableMapOf<String, Int>()
        var rungTotal = 0
        var pendingTotal = 0
        var refused = 0
        var removed = 0
        var stayed = 0
        repeat(60) { seed ->
            runBlocking {
                val random = Random(seed)
                val starts = listOf("2027-03-25T07:00:00Z", "2027-10-28T21:00:00Z", "2027-01-01T01:15:00Z", "2027-04-01T12:00:00Z")
                val device = Device(starts[seed % starts.size])
                device.deviceZone = ZoneId.of(DEVICE_ZONES[seed % DEVICE_ZONES.size])
                repeat(70) { step ->
                    val what =
                        try {
                            device.change(random, counts)
                        } catch (no: IllegalArgumentException) {
                            refused++
                            "refused"
                        } catch (no: IllegalStateException) {
                            refused++
                            "refused"
                        }
                    device.reschedule()
                    device.checkPending("seed $seed step $step $what")
                    removed += device.checkShown("seed $seed step $step $what")
                    stayed += device.phone.shown.size
                    pendingTotal += device.phone.pending.size
                    // time passes: minutes, hours, or now and then weeks without opening the app
                    val minutes =
                        when (random.nextInt(20)) {
                            0 -> random.nextInt(3, 50) * 24 * 60
                            in 1..5 -> random.nextInt(60, 40 * 60)
                            else -> random.nextInt(1, 90)
                        }
                    val from = device.now()
                    val until = from.plus(minutes.toLong(), ChronoUnit.MINUTES)
                    val expected = device.oracle().ringing(from, until)
                    val rung = device.passTo(until)
                    assertEquals(
                        expected,
                        rung,
                        "rung between $from and $until, seed $seed step $step after $what, zone ${device.oracle().zone} day start ${device.oracle().dayStart}",
                    )
                    rungTotal += rung.size
                }
            }
        }
        println(
            "changes $counts refused $refused rung $rungTotal pending $pendingTotal quota-silenced $quotaSilenced removed $removed stayed $stayed",
        )
        assertTrue(rungTotal > 2000, "too little rang: $rungTotal")
        assertTrue(removed > 300 && stayed > 3000, "notifications hardly came or went: removed $removed, stayed $stayed")
        assertTrue(quotaSilenced > 100, "the weekly quota hardly ever mattered: $quotaSilenced")
        assertTrue(counts.size >= 18, "not every kind of change happened: $counts")
    }

    @Test
    fun schedulingAndRingingWriteNothing(): Unit =
        runBlocking {
            val device = Device("2027-03-25T07:00:00Z")
            val random = Random(7)
            repeat(120) {
                try {
                    device.change(random, mutableMapOf())
                } catch (_: IllegalArgumentException) {
                } catch (_: IllegalStateException) {
                }
            }
            val tables = device.driver.table("SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name", 1).map { it[0]!! }

            fun dump() =
                tables.associateWith { table ->
                    val columns = device.driver.table("SELECT name FROM pragma_table_info('$table') ORDER BY cid", 1).map { it[0]!! }
                    device.driver.table("SELECT ${columns.joinToString()} FROM $table ORDER BY rowid", columns.size)
                }
            val before = dump()
            device.reschedule()
            device.passTo(device.now().plus(90, ChronoUnit.DAYS))
            assertEquals(before, dump())
        }
}
