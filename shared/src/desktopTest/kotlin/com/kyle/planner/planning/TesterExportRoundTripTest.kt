@file:Suppress("TooManyFunctions")

package com.kyle.planner.planning

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import com.kyle.planner.data.TestPlanner
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceId
import com.kyle.planner.domain.Project
import com.kyle.planner.domain.TimeEntry
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

/*
 * T-024, Tester's own round trip: a CSV reader written from RFC 4180 and an oracle that reads the raw tables with SQL
 * (no planner query, mapper or TimeStats code), over random histories.
 */

private const val DAY = 86_400_000L
private const val MINUTE = 60_000L
private const val FORMULA = "=+-@\t\r\n\uFF1D\uFF0B\uFF0D\uFF20"
private val COLUMNS = listOf("logical date", "item", "kind", "project", "parent task", "start", "end", "minutes", "manual")
private val STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx")

/** Strict RFC 4180: CRLF after every record, a quote only around a whole field and doubled inside it. */
internal fun testerCsv(text: String): List<List<String>> {
    val out = mutableListOf<List<String>>()
    var record = mutableListOf<String>()
    val field = StringBuilder()
    var state = 0 // 0 field start, 1 bare, 2 quoted, 3 after closing quote
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (state == 2) {
            if (c != '"') {
                field.append(c)
            } else if (i + 1 < text.length && text[i + 1] == '"') {
                field.append('"')
                i++
            } else {
                state = 3
            }
        } else if (c == ',') {
            record.add(field.toString())
            field.clear()
            state = 0
        } else if (c == '\r') {
            require(i + 1 < text.length && text[i + 1] == '\n') { "bare CR outside quotes at $i" }
            record.add(field.toString())
            field.clear()
            out.add(record)
            record = mutableListOf()
            state = 0
            i++
        } else {
            require(c != '\n') { "bare LF outside quotes at $i" }
            require(state != 3) { "text after a closing quote at $i" }
            if (c == '"') {
                require(state == 0) { "a quote inside an unquoted field at $i" }
                state = 2
            } else {
                field.append(c)
                state = 1
            }
        }
        i++
    }
    require(state == 0 && record.isEmpty() && field.isEmpty()) { "the file does not end with CRLF" }
    return out
}

/** UTF-8 that throws on a broken byte, byte-order mark required; the records without the header. */
internal fun testerRecords(bytes: ByteArray): List<List<String>> {
    val decoder =
        Charsets.UTF_8
            .newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
    val text = decoder.decode(ByteBuffer.wrap(bytes)).toString()
    assertEquals('\uFEFF', text.first(), "byte-order mark")
    val records = testerCsv(text.substring(1))
    assertEquals(COLUMNS, records.first())
    records.forEach { assertEquals(COLUMNS.size, it.size, "columns of $it") }
    return records.drop(1)
}

/** Undo of the formula guard, from the handoff's description only. */
private fun reveal(cell: String): String {
    val at = cell.indexOfFirst { it != '\'' }
    return if (at > 0 && cell[at] in FORMULA) cell.substring(1) else cell
}

private fun SqlDriver.raw(
    sql: String,
    columns: Int,
): List<List<String?>> =
    executeQuery(null, sql, { cursor ->
        val rows = mutableListOf<List<String?>>()
        while (cursor.next().value) rows += (0 until columns).map { cursor.getString(it) }
        QueryResult.Value(rows)
    }, 0)
        .value

private data class Expected(
    val id: String,
    val date: String,
    val itemId: String,
    val item: String,
    val kind: String,
    val project: String,
    val parent: String,
    val startMs: Long,
    val endMs: Long?,
    val durationMs: Long,
    val manual: String,
)

/** What the file must hold for [from]..[to], from the three tables as they are. */
@Suppress("CyclomaticComplexMethod") // one place that states, rule by rule, what belongs in a row
private fun oracle(
    driver: SqlDriver,
    from: LocalDate,
    to: LocalDate,
    nowMs: Long,
): List<Expected> {
    val items = driver.raw("SELECT id, title, kind, project_id, parent_id, deleted FROM item", 6).associateBy { it[0]!! }
    val projects = driver.raw("SELECT id, name FROM project", 2).associate { it[0]!! to it[1]!! }
    return driver
        .raw("SELECT id, occurrence_id, started_at, ended_at, manual, deleted FROM time_entry", 6)
        .mapNotNull { row6 ->
            val (id, occurrence, started) = row6
            val ended = row6[3]
            val manual = row6[4]
            val deleted = row6[5]
            if (deleted != "0" || occurrence == null || started == null) return@mapNotNull null
            val date = occurrence.substringAfterLast(':')
            val itemId = occurrence.substringBeforeLast(':')
            if (date < from.toString() || date > to.toString()) return@mapNotNull null
            val row = items[itemId]
            if (ended == null && row != null && row[5] != "0") return@mapNotNull null
            var up = row
            val seen = mutableSetOf<String>()
            while (up != null && up[3] == null && seen.add(up[0]!!)) up = up[4]?.let { items[it] }
            val start = started.toLong()
            val end = ended?.let { maxOf(it.toLong(), start) }
            Expected(
                id!!,
                date,
                itemId,
                row?.get(1) ?: "Deleted item",
                row?.get(2)?.lowercase() ?: "",
                up?.get(3)?.let { projects[it] } ?: "",
                row?.get(4)?.let { items[it]?.get(1) ?: "Deleted item" } ?: "",
                start,
                end,
                maxOf((end ?: nowMs) - start, 0),
                if (manual != "0") "yes" else "no",
            )
        }.sortedWith(compareBy({ it.date }, { it.startMs }, { it.id }))
}

private fun stamp(
    ms: Long,
    zone: ZoneId,
): String =
    STAMP.format(
        java.time.Instant
            .ofEpochMilli(ms)
            .atZone(zone),
    )

/** The file against the oracle, row for row, and the minutes by row, by day and by item and day. */
private fun check(
    bytes: ByteArray,
    want: List<Expected>,
    zone: ZoneId,
    context: String,
) {
    val got = testerRecords(bytes)
    assertEquals(want.size, got.size, "$context: rows")
    want.zip(got).forEach { (w, g) ->
        listOf(g[1], g[3], g[4]).forEach { assertTrue(it.isEmpty() || it[0] !in FORMULA, "$context: formula cell $it") }
        // a manual entry has no times in the file (D62); its stored start still decides its place
        val manual = w.manual == "yes"
        val expected =
            listOf(
                w.date,
                w.item,
                w.kind,
                w.project,
                w.parent,
                if (manual) "" else stamp(w.startMs, zone),
                if (manual) "" else w.endMs?.let { stamp(it, zone) } ?: "",
                w.manual,
            )
        val actual = listOf(g[0], reveal(g[1]), g[2], reveal(g[3]), reveal(g[4]), g[5], g[6], g[8])
        assertEquals(expected, actual, "$context: entry ${w.id}")
        // the offset makes the wall-clock time name the instant exactly (to the second)
        if (!manual) {
            assertEquals(
                w.startMs / 1000,
                java.time.OffsetDateTime
                    .parse(g[5])
                    .toEpochSecond(),
                context,
            )
        }
        val minutes = g[7].toLong()
        assertTrue(minutes - w.durationMs / MINUTE in 0..1, "$context: ${w.id} has $minutes min for ${w.durationMs} ms")
    }
    val minutes = got.map { it[7].toLong() }
    want.indices.groupBy { want[it].date }.forEach { (day, rows) ->
        assertEquals(rows.sumOf { want[it].durationMs } / MINUTE, rows.sumOf { minutes[it] }, "$context: day $day")
    }
    want.indices.groupBy { want[it].date to want[it].itemId }.forEach { (key, rows) ->
        val off = rows.sumOf { minutes[it] } - rows.sumOf { want[it].durationMs } / MINUTE
        assertTrue(off in 0..1, "$context: item $key off by $off")
    }
}

private val PIECES =
    listOf(
        "a",
        "B",
        " ",
        "  ",
        ",",
        "\"",
        "\"\"",
        "'",
        "''",
        "\r",
        "\n",
        "\r\n",
        "\t",
        "=",
        "+",
        "-",
        "@",
        ";",
        "|",
        "é",
        "ß",
        "日本",
        "🎯",
        "👨‍👩‍👧",
        "\uFF1D",
        "\uFF20",
        "\u2028",
        "\uFEFF",
        "1+1",
        "cmd|' /C calc'!A0",
        "2026-12-24",
    )

private fun Random.words(): String = (0 until nextInt(0, 6)).joinToString("") { PIECES[nextInt(PIECES.size)] }

private val ZONES =
    listOf("UTC", "Europe/Berlin", "America/St_Johns", "Australia/Lord_Howe", "Asia/Kathmandu", "America/Sao_Paulo", "Pacific/Chatham")

/** Instants next to which clocks jump in one of [ZONES], and the test's "today". */
private val ANCHORS =
    listOf(
        "2026-03-29T01:00:00Z",
        "2026-10-25T01:00:00Z",
        "2026-03-08T05:30:00Z",
        "2026-11-01T04:30:00Z",
        "2026-04-04T15:00:00Z",
        "2026-10-03T15:30:00Z",
        "2026-12-24T10:00:00Z",
        "2026-12-31T23:30:00Z",
    ).map { Instant.parse(it).toEpochMilliseconds() }

private val FIRST = LocalDate(2026, 1, 1)
private val LAST = LocalDate(2027, 12, 31)

private class History(
    seed: Int,
) {
    val random = Random(seed)
    val t = TestPlanner("d")
    val planning = Planning(t.planner)
    val zoneId = ZONES[seed % ZONES.size]
    val zone: ZoneId = ZoneId.of(zoneId)
    private val dayStart = LocalTime(random.nextInt(0, 6), if (random.nextBoolean()) 0 else 30)
    private val dates = mutableListOf<LocalDate>()

    suspend fun build() {
        t.planner.settings.update { it.copy(dayStart = dayStart, timeZoneId = zoneId) }
        val projects = (0 until random.nextInt(0, 4)).map { "p$it" }
        projects.forEach { t.planner.projects.create(Project(it, random.words().ifBlank { "P $it" })) }
        val items = (0 until random.nextInt(1, 12)).map { "i$it" }
        items.forEachIndexed { n, id ->
            val parent = if (n > 0 && random.nextInt(3) == 0) items[random.nextInt(n)] else null
            val project = if (parent == null && projects.isNotEmpty() && random.nextBoolean()) projects.random(random) else null
            val kind = if (random.nextInt(4) == 0) ItemKind.HABIT else ItemKind.TASK
            t.planner.items.create(Item(id, kind, random.words().ifBlank { "T $n" }, projectId = project, parentId = parent))
        }
        repeat(random.nextInt(0, 70)) { entry(it, items) }
        change(items, projects)
    }

    private suspend fun entry(
        n: Int,
        items: List<String>,
    ) {
        val start = ANCHORS[random.nextInt(ANCHORS.size)] + random.nextLong(-2 * DAY, 2 * DAY) / if (random.nextBoolean()) 1 else 48
        val length =
            when (random.nextInt(6)) {
                0 -> 0L
                1 -> random.nextLong(0, MINUTE)
                2 -> random.nextInt(1, 1441) * MINUTE
                3 -> random.nextLong(0, 30 * MINUTE)
                4 -> random.nextLong(0, 30 * MINUTE)
                else -> random.nextLong(0, 40 * 60 * MINUTE)
            }
        // the line's day: the start's UTC day, sometimes a neighbour (+1 day lines, manual logs on other days)
        val day = LocalDate.fromEpochDays((start / DAY + random.nextInt(-1, 2)).toInt())
        dates += day
        val item = if (random.nextInt(15) == 0) "nowhere" else items.random(random)
        val running = random.nextInt(12) == 0 && start < t.clock.nowMs
        val end = if (running) null else Instant.fromEpochMilliseconds(start + length)
        val id = "e${random.nextInt(1000, 9999)}-$n"
        val entry = TimeEntry(id, OccurrenceId.of(item, day), Instant.fromEpochMilliseconds(start), end, random.nextInt(4) == 0)
        t.planner.timeEntries.create(entry)
        if (random.nextInt(10) == 0) t.planner.timeEntries.delete(id)
    }

    /** Renames, deletes and sometimes the 30-day purge, after the time was logged. */
    private suspend fun change(
        items: List<String>,
        projects: List<String>,
    ) {
        t.clock.nowMs = Instant.parse("2027-01-02T12:00:00Z").toEpochMilliseconds()
        projects.forEach { p ->
            if (random.nextInt(3) == 0) t.planner.projects.update(p) { it.copy(name = "new " + random.words()) }
        }
        items.forEach { id ->
            if (random.nextInt(5) == 0 && t.planner.items.get(id) != null) {
                t.planner.items.update(id) { it.copy(title = "renamed " + random.words()) }
            }
        }
        items.forEach { if (random.nextInt(4) == 0 && t.planner.items.get(it) != null) t.planner.items.delete(it) }
        projects.forEach { if (random.nextInt(4) == 0 && t.planner.projects.get(it) != null) t.planner.projects.delete(it) }
        if (random.nextBoolean()) {
            t.clock.nowMs += 31 * DAY
            t.planner.trash.purge()
        }
    }

    fun ranges(): List<Pair<LocalDate, LocalDate>> {
        val some =
            (0 until 4).map {
                val a = if (dates.isEmpty()) FIRST else dates.random(random)
                val b = if (dates.isEmpty()) LAST else dates.random(random)
                if (a <= b) a to b else b to a
            }
        val single = dates.shuffled(random).take(2).map { it to it }
        return some + single + (FIRST to LAST)
    }
}

/** Stats as it selected its entries before T-024 (copied from t-023-reminders), for the "unchanged" check. */
private fun oldByDay(
    data: PlanningData,
    from: LocalDate,
    to: LocalDate,
    now: Instant,
): Map<LocalDate, Long> {
    val byDay =
        data.timeEntries
            .mapNotNull { e ->
                OccurrenceId
                    .parseOrNull(e.occurrenceId)
                    ?.second
                    ?.takeIf { it in from..to }
                    ?.let { it to e.duration(now) }
            }.groupBy({ it.first }, { it.second })
    return from.datesTo(to).associateWith { day ->
        (byDay[day] ?: emptyList()).fold(kotlin.time.Duration.ZERO) { a, b -> a + b }.inWholeMinutes
    }
}

private fun oldByItem(
    data: PlanningData,
    from: LocalDate,
    to: LocalDate,
    now: Instant,
): Map<String, Long> =
    data.timeEntries
        .filter { e -> OccurrenceId.parseOrNull(e.occurrenceId)?.second?.let { it in from..to } ?: false }
        .groupBy { OccurrenceId.parse(it.occurrenceId).first }
        .mapValues { (_, entries) -> entries.fold(kotlin.time.Duration.ZERO) { a, e -> a + e.duration(now) }.inWholeMinutes }

class TesterExportRoundTripTest {
    @Test
    fun randomHistoriesComeBackRowForRowAndStatsAgree() =
        runTest {
            var rows = 0
            var running = 0
            var manual = 0
            var deletedNames = 0
            var stubs = 0
            repeat(150) { seed ->
                val h = History(seed)
                h.build()
                stubs +=
                    h.t.driver
                        .raw("SELECT entity_id FROM field_clock WHERE field = 'erased'", 1)
                        .size
                val tables = listOf("time_entry", "item", "project", "settings", "change_log", "field_clock", "meta")
                val before = tables.map { h.t.rows(it) }
                h.ranges().forEach { (from, to) ->
                    val context = "seed $seed, $from..$to, ${h.zoneId}"
                    val file = h.planning.export.timeLog(from, to)
                    val want = oracle(h.t.driver, from, to, h.t.clock.nowMs)
                    assertEquals("planner-time-log_${from}_to_$to.csv", file.name)
                    assertEquals(want.size, file.rows, context)
                    check(file.bytes, want, h.zone, context)
                    rows += want.size
                    running += want.count { it.endMs == null }
                    manual += want.count { it.manual == "yes" }
                    deletedNames += want.count { it.item == "Deleted item" }

                    if (from.toEpochDays() + 1000 > to.toEpochDays()) {
                        val summary = h.planning.stats.summary(from, to)
                        val byDay = want.groupBy { LocalDate.parse(it.date) }.mapValues { (_, d) -> d.sumOf { it.durationMs } / MINUTE }
                        assertEquals(byDay.filterValues { it > 0 }, summary.minutesByDay.filterValues { it > 0 }, context)
                        val byItem = want.groupBy { it.itemId }.mapValues { (_, d) -> d.sumOf { it.durationMs } / MINUTE }
                        assertEquals(byItem, summary.minutesByItem, context)
                        val data = PlanningStore(h.t.planner).loadAll()
                        val now =
                            h.t.planner.dayClock
                                .now()
                        assertEquals(oldByDay(data, from, to, now), TimeStats.minutesByDay(data, from, to, now), context)
                        assertEquals(oldByItem(data, from, to, now), TimeStats.minutesByItem(data, from, to, now), context)
                    }
                }
                assertEquals(before, tables.map { h.t.rows(it) }, "seed $seed: the export wrote something")
            }
            println("TESTER: $rows rows compared, $manual manual, $running running, $deletedNames unnamed, $stubs purge stubs")
            assertTrue(rows > 5_000 && manual > 1_000 && running > 100 && deletedNames > 100 && stubs > 50, "weak histories")
        }

    @Test
    fun hostileNamesSurviveInAllThreeNameColumns() =
        runTest {
            val names =
                listOf(
                    "=1+1",
                    "'=1+1",
                    "''=1+1",
                    "'''@x",
                    "'",
                    "''",
                    "'a",
                    "-",
                    "+",
                    "\t=1",
                    "\r=1",
                    "\n=1",
                    "\r\n",
                    " =1",
                    " lead and trail ",
                    "a,=b",
                    "a\n=b",
                    "\",=1,\"",
                    "\"",
                    "\"\"",
                    "a;=1",
                    "\uFEFF=1",
                    "👨‍👩‍👧 family",
                    "Ｚ＝",
                    "＝1",
                    "＋1",
                    "－1",
                    "＠a",
                )
            val t = TestPlanner("d")
            val planning = Planning(t.planner)
            names.forEachIndexed { n, name ->
                t.planner.projects.create(Project("p$n", name))
                t.planner.items.create(Item("parent$n", ItemKind.TASK, name, projectId = "p$n"))
                t.planner.items.create(Item("child$n", ItemKind.TASK, name, parentId = "parent$n"))
                val at = Instant.fromEpochMilliseconds(TestPlanner.START_MS + n * MINUTE)
                val line = OccurrenceId.of("child$n", LocalDate(2026, 12, 24))
                t.planner.timeEntries.create(TimeEntry("e$n", line, at, at))
            }

            val day = LocalDate(2026, 12, 24)
            val records = testerRecords(planning.export.timeLog(day, day).bytes)

            assertEquals(names.size, records.size)
            records.zip(names).forEach { (record, name) ->
                listOf(record[1], record[3], record[4]).forEach { cell ->
                    assertEquals(name, reveal(cell), "reversible: $cell")
                    assertTrue(cell.isEmpty() || cell[0] !in FORMULA, "a cell that starts a formula: $cell")
                }
            }
        }

    @Test
    fun theSameLogReadInAnotherTimeZoneNamesTheSameInstantsOnTheSameDays() =
        runTest {
            val t = TestPlanner("d")
            val planning = Planning(t.planner)
            t.planner.items.create(Item("a", ItemKind.TASK, "A"))
            // the two passes through 02:30 in Berlin, and across the spring gap
            listOf(
                "2026-10-25" to ("2026-10-25T00:30:00Z" to "2026-10-25T00:31:00Z"),
                "2026-10-25" to ("2026-10-25T01:30:00Z" to "2026-10-25T01:31:00Z"),
                "2026-03-28" to ("2026-03-29T00:59:30Z" to "2026-03-29T01:00:30Z"),
            ).forEachIndexed { n, (day, span) ->
                val line = OccurrenceId.of("a", LocalDate.parse(day))
                t.planner.timeEntries.create(TimeEntry("e$n", line, Instant.parse(span.first), Instant.parse(span.second)))
            }

            suspend fun cells(zone: String): List<List<String>> {
                t.planner.settings.update { it.copy(timeZoneId = zone) }
                return testerRecords(planning.export.timeLog(FIRST, LAST).bytes).map { listOf(it[0], it[5], it[6], it[7]) }
            }

            assertEquals(
                listOf(
                    listOf("2026-03-28", "2026-03-29T01:59:30+01:00", "2026-03-29T03:00:30+02:00", "1"),
                    listOf("2026-10-25", "2026-10-25T02:30:00+02:00", "2026-10-25T02:31:00+02:00", "1"),
                    listOf("2026-10-25", "2026-10-25T02:30:00+01:00", "2026-10-25T02:31:00+01:00", "1"),
                ),
                cells("Europe/Berlin"),
            )
            assertEquals(
                listOf(
                    listOf("2026-03-28", "2026-03-28T20:59:30-04:00", "2026-03-28T21:00:30-04:00", "1"),
                    listOf("2026-10-25", "2026-10-24T20:30:00-04:00", "2026-10-24T20:31:00-04:00", "1"),
                    listOf("2026-10-25", "2026-10-24T21:30:00-04:00", "2026-10-24T21:31:00-04:00", "1"),
                ),
                cells("America/New_York"),
            )
        }

    @Test
    fun rangeEndsAreInclusiveAndFollowTheLineNotTheClock() =
        runTest {
            val t = TestPlanner("d")
            val planning = Planning(t.planner)
            t.planner.settings.update { it.copy(dayStart = LocalTime(2, 0)) }
            t.planner.items.create(Item("a", ItemKind.HABIT, "A"))
            val from = LocalDate(2026, 12, 21)
            val to = LocalDate(2026, 12, 27)
            // (line day, clock time): +1 day lines at both ends, and a line whose clock time is far outside the range
            listOf(
                "2026-12-20" to "2026-12-21T01:00:00Z", // +1 day of the day before: out although its clock day is in
                "2026-12-21" to "2026-12-21T12:00:00Z",
                "2026-12-27" to "2026-12-28T01:59:00Z", // +1 day of the last day: in
                "2026-12-28" to "2026-12-27T12:00:00Z",
                "2026-12-22" to "2027-03-01T12:00:00Z",
            ).forEachIndexed { n, (day, at) ->
                val line = OccurrenceId.of("a", LocalDate.parse(day))
                val start = Instant.parse(at)
                val end = Instant.fromEpochMilliseconds(start.toEpochMilliseconds() + MINUTE)
                t.planner.timeEntries.create(TimeEntry("e$n", line, start, end))
            }

            val records = testerRecords(planning.export.timeLog(from, to).bytes)

            assertEquals(listOf("2026-12-21", "2026-12-22", "2026-12-27"), records.map { it[0] })
            assertEquals("2026-12-28T01:59:00+00:00", records.last()[5])
        }
}
