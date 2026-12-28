package com.kyle.planner.planning

import kotlinx.datetime.TimeZone
import kotlinx.datetime.offsetAt
import kotlinx.datetime.toLocalDateTime
import kotlin.math.abs
import kotlin.time.Instant

/**
 * The export file (T-024): UTF-8 with a byte-order mark (Excel on Windows reads a file without one in the machine's
 * ANSI code page and garbles every accented letter), RFC 4180 quoting, CRLF after every line.
 */
object TimeLogCsv {
    val HEADER = listOf("logical date", "item", "kind", "project", "parent task", "start", "end", "minutes", "manual")

    private const val BOM = "\uFEFF"
    private const val END_OF_LINE = "\r\n"
    private const val SECONDS_PER_MINUTE = 60
    private const val MINUTES_PER_HOUR = 60

    /** What makes a spreadsheet read a cell as a formula, the full-width forms included. */
    private const val FORMULA_STARTS = "=+-@\t\r\n\uFF1D\uFF0B\uFF0D\uFF20"

    /** The bytes of the file; times are shown in [zone]. */
    fun encode(
        rows: List<TimeLogRow>,
        zone: TimeZone,
    ): ByteArray {
        val text = StringBuilder(BOM)
        line(text, HEADER)
        rows.forEach { row ->
            line(
                text,
                listOf(
                    row.date.toString(),
                    harmless(row.item),
                    row.kind,
                    harmless(row.project),
                    harmless(row.parentTask),
                    row.start?.let { time(it, zone) }.orEmpty(),
                    row.end?.let { time(it, zone) }.orEmpty(),
                    row.minutes.toString(),
                    if (row.manual) "yes" else "no",
                ),
            )
        }
        return text.toString().encodeToByteArray()
    }

    /**
     * A name as a spreadsheet will not run it: one that starts with a formula character gets an apostrophe in front.
     * So does one that already is apostrophes followed by such a character, which keeps this reversible: drop one
     * apostrophe from a cell that is apostrophes followed by a formula character.
     */
    fun harmless(name: String): String {
        val first = name.firstOrNull { it != '\'' }
        return if (first != null && first in FORMULA_STARTS) "'$name" else name
    }

    /** "2026-12-24T10:00:00+01:00": the wall-clock time of [zone] and its offset from UTC at that instant. */
    fun time(
        instant: Instant,
        zone: TimeZone,
    ): String {
        val at = instant.toLocalDateTime(zone)
        val offset = zone.offsetAt(instant).totalSeconds / SECONDS_PER_MINUTE
        val sign = if (offset < 0) "-" else "+"
        val hours = two(abs(offset) / MINUTES_PER_HOUR)
        val minutes = two(abs(offset) % MINUTES_PER_HOUR)
        return "${at.date}T${two(at.hour)}:${two(at.minute)}:${two(at.second)}$sign$hours:$minutes"
    }

    private fun two(n: Int) = n.toString().padStart(2, '0')

    private fun line(
        out: StringBuilder,
        fields: List<String>,
    ) {
        fields.joinTo(out, ",") { quoted(it) }
        out.append(END_OF_LINE)
    }

    /** RFC 4180: quoted when it holds a quote, a comma or a line break (";" and tab too, for other spreadsheets). */
    private fun quoted(field: String): String = if (field.any { it in "\",\r\n;\t" }) "\"" + field.replace("\"", "\"\"") + "\"" else field
}
