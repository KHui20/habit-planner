package com.kyle.planner.planning

import app.cash.sqldelight.db.QueryResult
import com.kyle.planner.data.TestPlanner
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceId
import com.kyle.planner.domain.Project
import com.kyle.planner.domain.TimeEntry
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val DAY_MS = 86_400_000L
private const val MINUTE_MS = 60_000L

/** A strict RFC 4180 reader for the round trip: CRLF ends a record, quotes only around a whole field. */
private fun parseCsv(text: String): List<List<String>> {
    val records = mutableListOf<List<String>>()
    var fields = mutableListOf<String>()
    var i = 0
    while (i < text.length) {
        val field = StringBuilder()
        i = if (text[i] == '"') quotedField(text, i + 1, field) else bareField(text, i, field)
        fields.add(field.toString())
        if (i < text.length && text[i] == ',') {
            i++
        } else {
            check(text.startsWith("\r\n", i)) { "a record must end in CRLF, at $i" }
            i += 2
            records.add(fields)
            fields = mutableListOf()
        }
    }
    return records
}

/** Reads a quoted field from [start], just inside its quote; returns where it ends. */
private fun quotedField(
    text: String,
    start: Int,
    field: StringBuilder,
): Int {
    var i = start
    while (true) {
        check(i < text.length) { "unclosed quote" }
        val quote = text[i] == '"'
        if (quote && text.getOrNull(i + 1) != '"') return i + 1
        field.append(text[i])
        i += if (quote) 2 else 1
    }
}

private fun bareField(
    text: String,
    start: Int,
    field: StringBuilder,
): Int {
    var i = start
    while (i < text.length && text[i] != ',' && text[i] != '\r') {
        check(text[i] != '"' && text[i] != '\n') { "a bare quote or line break in an unquoted field" }
        field.append(text[i++])
    }
    return i
}

/** The reverse of the formula guard, written from its description: one apostrophe off apostrophes-then-formula. */
private fun unguard(cell: String): String =
    if (Regex("^'+[=+\\-@\t\r\n\uFF1D\uFF0B\uFF0D\uFF20].*", RegexOption.DOT_MATCHES_ALL).matches(cell)) cell.drop(1) else cell

private data class Parsed(
    val date: LocalDate,
    val item: String,
    val kind: String,
    val project: String,
    val parent: String,
    val start: Instant?,
    val end: Instant?,
    val minutes: Long,
    val manual: Boolean,
)

private fun read(file: ExportFile): List<Parsed> {
    val text = file.bytes.decodeToString()
    assertEquals('\uFEFF', text.first(), "byte-order mark")
    val records = parseCsv(text.drop(1))
    assertEquals(TimeLogCsv.HEADER, records.first())
    return records.drop(1).map { f ->
        assertEquals(TimeLogCsv.HEADER.size, f.size)
        Parsed(
            LocalDate.parse(f[0]),
            unguard(f[1]),
            f[2],
            unguard(f[3]),
            unguard(f[4]),
            f[5].takeIf { it.isNotEmpty() }?.let { Instant.parse(it) },
            f[6].takeIf { it.isNotEmpty() }?.let { Instant.parse(it) },
            f[7].toLong(),
            f[8] == "yes",
        )
    }
}

/** T-024: the CSV against the time log, row for row. */
class TimeLogExportTest {
    private val t = TestPlanner("d")
    private val planning = Planning(t.planner)
    private val from = LocalDate(2026, 10, 19)
    private val to = LocalDate(2026, 12, 31)
    private var entries = 0

    private suspend fun item(
        id: String,
        title: String,
        kind: ItemKind = ItemKind.TASK,
        project: String? = null,
        parent: String? = null,
    ) = t.planner.items.create(Item(id, kind, title, projectId = project, parentId = parent))

    /** A stored entry on the line of [item] on [date]; times are ISO instants, a null [end] is a running timer. */
    private suspend fun log(
        item: String,
        date: String,
        start: String,
        end: String?,
        manual: Boolean = false,
    ) {
        val id = "e-" + (++entries).toString().padStart(3, '0')
        val line = OccurrenceId.of(item, LocalDate.parse(date))
        t.planner.timeEntries.create(TimeEntry(id, line, Instant.parse(start), end?.let { Instant.parse(it) }, manual))
    }

    /** The time log as the table holds it: what is not deleted and logged on a line of the range. */
    private fun stored(): List<List<String?>> =
        t.rows("time_entry").filter { row ->
            val (_, occurrence) = row
            row[5] == "0" && LocalDate.parse(occurrence!!.takeLast(10)) in from..to
        }

    private fun changes(): Long =
        t.driver
            .executeQuery(null, "SELECT total_changes()", { cursor ->
                cursor.next()
                QueryResult.Value(cursor.getLong(0)!!)
            }, 0)
            .value

    private val names =
        listOf(
            "Plain",
            "Comma, separated",
            "Say \"hello\"",
            "\"quoted whole\"",
            "two\nlines",
            "windows\r\nlines",
            "lone\rreturn",
            "=1+1",
            "=HYPERLINK(\"http://x\",\"y\")",
            "+4 reps",
            "-5 kg",
            "@home",
            "\tindented",
            "\rfirst",
            "'=already quoted",
            "''+twice",
            "'plain apostrophe",
            "  spaced  ",
            "semi;colon",
            "Zoë — 日本 🎯",
        )

    /** Every kind of line the export has to carry, plus three entries it must leave out. */
    private suspend fun aFullLog() {
        t.planner.settings.update { it.copy(dayStart = LocalTime(2, 0), timeZoneId = "Europe/Berlin") }
        t.planner.projects.create(Project("p", "=Home, \"sweet\"\nhome"))
        names.forEachIndexed { n, name ->
            item("i$n", name, project = "p".takeIf { n % 2 == 0 })
            val day = "2026-12-" + (1 + n).toString().padStart(2, '0')
            log("i$n", day, "${day}T08:00:00Z", "${day}T08:${10 + n}:30Z", manual = n % 3 == 0)
        }
        item("habit", "Stretch", ItemKind.HABIT)
        item("child", "Child", parent = "i7")
        item("grandchild", "Grandchild", parent = "child")
        log("grandchild", "2026-12-22", "2026-12-22T09:00:00Z", "2026-12-22T09:30:00Z")
        // +1 day: 01:30 local on the 23rd still belongs to the 22nd (day start 02:00)
        log("habit", "2026-12-22", "2026-12-23T00:30:00Z", "2026-12-23T00:45:00Z")
        // across midnight
        log("habit", "2026-12-20", "2026-12-20T22:50:00Z", "2026-12-20T23:10:00Z")
        // the night the clocks go back in Berlin: 02:30 happens twice
        log("habit", "2026-10-24", "2026-10-25T00:30:00Z", "2026-10-25T01:30:00Z")
        // a running timer (the test clock is at 2026-12-24T10:00:00Z)
        log("habit", "2026-12-24", "2026-12-24T09:15:20Z", null)
        // outside the range, and a deleted entry: in neither
        log("habit", "2027-01-01", "2027-01-01T08:00:00Z", "2027-01-01T09:00:00Z")
        log("habit", "2026-10-18", "2026-10-18T08:00:00Z", "2026-10-18T09:00:00Z")
        log("habit", "2026-12-02", "2026-12-02T08:00:00Z", "2026-12-02T09:00:00Z")
        t.planner.timeEntries.delete("e-" + entries.toString().padStart(3, '0'))
    }

    /** The stored entries as (day, title, kind, start, end, manual), in the order of the file. */
    private fun storedRows(): List<List<Any?>> {
        val items =
            t.planner.db.itemQueries
                .selectAll()
                .executeAsList()
                .associateBy { it.id }
        return stored()
            .map { row ->
                val item = items.getValue(row[1]!!.dropLast(11))
                val manual = row[4] == "1"
                // a manual entry is exported without its times (D62), but still takes its place by them
                val start = row[2]!!.toLong().takeUnless { manual }
                val end = row[3]?.toLong()?.takeUnless { manual }
                row[2]!!.toLong() to listOf(row[1]!!.takeLast(10), item.title, item.kind.lowercase(), start, end, manual)
            }.sortedWith(compareBy({ it.second[0] as String }, { it.first }))
            .map { it.second }
    }

    @Test
    fun everyRowOfTheTimeLogComesBackFromTheFile() =
        runTest {
            aFullLog()

            val before = changes()
            val file = planning.export.timeLog(from, to)
            assertEquals(before, changes(), "the export writes nothing")

            val rows = read(file)
            assertEquals(stored().size, file.rows)
            assertEquals(names.size + 5, rows.size)
            val got =
                rows.map {
                    listOf(
                        it.date.toString(),
                        it.item,
                        it.kind,
                        it.start?.toEpochMilliseconds(),
                        it.end?.toEpochMilliseconds(),
                        it.manual,
                    )
                }
            assertEquals(storedRows(), got)

            val byName = rows.associateBy { it.item }
            assertEquals("=Home, \"sweet\"\nhome", byName.getValue("Plain").project)
            assertEquals("", byName.getValue("Comma, separated").project)
            assertEquals("Child", byName.getValue("Grandchild").parent)
            assertEquals("", byName.getValue("Plain").parent)
            // a subtask's project is that of its nearest parent with one (i7 has none, i0 has)
            assertEquals("", byName.getValue("Grandchild").project)

            val summary = planning.stats.summary(from, to)
            val byDay = rows.groupBy { it.date }.mapValues { (_, day) -> day.sumOf { it.minutes } }
            assertEquals(summary.minutesByDay.filterValues { it > 0 }, byDay)
            assertEquals(summary.minutes, rows.sumOf { it.minutes })

            val text = file.bytes.decodeToString()
            assertTrue("2026-10-25T02:30:00+02:00,2026-10-25T02:30:00+01:00,60" in text, "the repeated hour")
            assertTrue("2026-12-22,Stretch,habit,,,2026-12-23T01:30:00+01:00," in text, "+1 day")
            assertTrue("2026-12-24T10:15:20+01:00,,44,no" in text, "a running timer has no end")
        }

    @Test
    fun formulaNamesAreNeverAtTheStartOfACell() =
        runTest {
            names.forEachIndexed { n, name ->
                item("i$n", name)
                log("i$n", "2026-12-01", "2026-12-01T08:00:00Z", "2026-12-01T08:05:00Z")
            }

            val cells =
                parseCsv(
                    planning.export
                        .timeLog(from, to)
                        .bytes
                        .decodeToString()
                        .drop(1),
                ).drop(1).map { it[1] }

            assertEquals(names.size, cells.size)
            assertTrue(cells.none { it.first() in "=+-@\t\r\n" })
            assertEquals(names.sorted(), cells.map { unguard(it) }.sorted())
            assertTrue("'=1+1" in cells && "''=already quoted" in cells && "'plain apostrophe" in cells)
        }

    @Test
    fun aManualEntryHasNoStartOrEndAndEverythingElseOfATimedOne() =
        runTest {
            t.planner.projects.create(Project("p", "Home"))
            item("a", "A", project = "p")
            // typed on the 24th for the line of the 1st: the stored times are those of the typing
            log("a", "2026-12-01", "2026-12-24T09:35:00Z", "2026-12-24T10:00:00Z", manual = true)
            log("a", "2026-12-01", "2026-12-01T08:00:00Z", "2026-12-01T08:10:00Z")

            val file = planning.export.timeLog(from, to)

            assertEquals(
                "2026-12-01,A,task,Home,,2026-12-01T08:00:00+00:00,2026-12-01T08:10:00+00:00,10,no\r\n" +
                    "2026-12-01,A,task,Home,,,,25,yes\r\n",
                file.bytes.decodeToString().substringAfter("\r\n"),
            )
            assertEquals(35, planning.stats.summary(from, to).minutes)
        }

    @Test
    fun minutesAddUpToStatsByDayAndStayCloseByItem() =
        runTest {
            item("a", "A")
            item("b", "B")
            // three times 40 s for a and one 50 s for b: 2 min 50 s on the day, so 2 minutes in Stats
            log("a", "2026-12-01", "2026-12-01T08:00:00Z", "2026-12-01T08:00:40Z")
            log("b", "2026-12-01", "2026-12-01T08:01:00Z", "2026-12-01T08:01:50Z")
            log("a", "2026-12-01", "2026-12-01T08:02:00Z", "2026-12-01T08:02:40Z")
            log("a", "2026-12-01", "2026-12-01T08:03:00Z", "2026-12-01T08:03:40Z")

            val rows = read(planning.export.timeLog(from, to))
            val summary = planning.stats.summary(from, to)

            assertContentEquals(listOf(0L, 0L, 1L, 1L), rows.map { it.minutes })
            assertEquals(2, summary.minutes)
            assertEquals(mapOf("a" to 2L, "b" to 0L), summary.minutesByItem)
            assertEquals(2, rows.filter { it.item == "A" }.sumOf { it.minutes })
        }

    @Test
    fun deletedAndPurgedItemsKeepTheirNamesAndTheirSubtasksTheirProject() =
        runTest {
            t.planner.projects.create(Project("p", "Garage"))
            item("parent", "Tidy", project = "p")
            item("child", "Boxes", parent = "parent")
            log("child", "2026-12-24", "2026-12-24T08:00:00Z", "2026-12-24T08:20:00Z")
            log("nowhere", "2026-12-24", "2026-12-24T09:00:00Z", "2026-12-24T09:05:00Z")
            t.planner.writer.write { it.projects.delete("p") }
            val wanted = listOf(listOf("Boxes", "task", "Garage", "Tidy"), listOf(TimeLogExport.NO_NAME, "", "", ""))

            suspend fun names() =
                read(planning.export.timeLog(from, LocalDate(2027, 3, 1))).map { listOf(it.item, it.kind, it.project, it.parent) }
            assertEquals(wanted, names(), "deleted")

            t.clock.nowMs += 31 * DAY_MS
            val purged = t.planner.trash.purge()

            assertEquals(setOf("parent", "child"), purged.stubbedItems)
            assertEquals(wanted, names(), "stubs")
        }

    @Test
    fun anEmptyRangeHasOnlyTheHeaderAndABackwardsOneIsRefused() =
        runTest {
            item("a", "A")
            log("a", "2026-12-24", "2026-12-24T08:00:00Z", "2026-12-24T08:00:00Z")
            val day = LocalDate(2026, 12, 1)

            val file = planning.export.timeLog(day, day)

            assertEquals(0, file.rows)
            assertEquals("\uFEFF" + TimeLogCsv.HEADER.joinToString(",") + "\r\n", file.bytes.decodeToString())
            assertEquals("planner-time-log_2026-12-01_to_2026-12-01.csv", file.name)
            assertFailsWith<IllegalArgumentException> { planning.export.timeLog(day, LocalDate(2026, 11, 30)) }
        }

    @Test
    fun offsetsWestOfUtcAndHalfHourZonesAreWrittenOut() {
        val instant = Instant.parse("2026-12-24T10:00:59.900Z")

        assertEquals("2026-12-24T05:00:59-05:00", TimeLogCsv.time(instant, TimeZone.of("America/New_York")))
        assertEquals("2026-12-24T15:30:59+05:30", TimeLogCsv.time(instant, TimeZone.of("Asia/Kolkata")))
        assertEquals("2026-12-24T06:30:59-03:30", TimeLogCsv.time(instant, TimeZone.of("America/St_Johns")))
        assertEquals("2026-12-24T10:00:59+00:00", TimeLogCsv.time(instant, TimeZone.UTC))
    }

    @Test
    fun manyEntriesKeepTheirSum() =
        runTest {
            item("a", "A")
            val start = Instant.parse("2026-12-01T00:00:00Z").toEpochMilliseconds()
            val entries =
                (0 until 5_000).map { n ->
                    val at = Instant.fromEpochMilliseconds(start + n * MINUTE_MS)
                    val line = OccurrenceId.of("a", LocalDate(2026, 12, 1 + n % 28))
                    TimeEntry("m$n", line, at, Instant.fromEpochMilliseconds(at.toEpochMilliseconds() + 37_123L + n))
                }
            t.planner.writer.write { write -> entries.forEach { write.timeEntries.create(it) } }

            val rows = read(planning.export.timeLog(LocalDate(1900, 1, 1), LocalDate(2100, 12, 31)))

            assertEquals(5_000, rows.size)
            assertEquals(planning.stats.summary(from, to).minutes, rows.sumOf { it.minutes })
        }
}
