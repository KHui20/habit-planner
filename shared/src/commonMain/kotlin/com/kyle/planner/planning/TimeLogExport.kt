package com.kyle.planner.planning

import com.kyle.planner.domain.OccurrenceId
import com.kyle.planner.domain.TimeEntry
import kotlinx.datetime.LocalDate
import kotlin.time.Duration
import kotlin.time.Instant

/** What the export says about an item, taken from its row whether that row is live, deleted or a purge stub (D57). */
data class ExportItem(
    val title: String,
    val kind: String,
    val projectId: String?,
    val parentId: String?,
)

/** Every item row and every project name there is, by id. */
data class ExportNames(
    val items: Map<String, ExportItem>,
    val projects: Map<String, String>,
)

/**
 * One time entry as a line of the export. A manual entry has no [start] or [end] (D62): all it stores is when it was
 * typed. A running timer has no [end].
 */
data class TimeLogRow(
    val date: LocalDate,
    val item: String,
    val kind: String,
    val project: String,
    val parentTask: String,
    val start: Instant?,
    val end: Instant?,
    val minutes: Long,
    val manual: Boolean,
)

/** The time log as rows (T-024): the entries Stats counts for the days asked for, one row each. */
object TimeLogExport {
    /** What Stats calls an item it has no row of. */
    const val NO_NAME = "Deleted item"

    /**
     * The rows for [from]..[to] by day, then start. [entries] are those of the totals query, [now] the instant a running
     * timer is counted up to.
     */
    fun rows(
        entries: List<TimeEntry>,
        names: ExportNames,
        from: LocalDate,
        to: LocalDate,
        now: Instant,
    ): List<TimeLogRow> {
        val counted = TimeStats.counted(entries, from, to)
        val minutes = minutesByEntry(counted, now)
        return counted
            .sortedWith(compareBy({ it.first }, { it.second.startedAt }, { it.second.id }))
            .map { (date, entry) ->
                val id = OccurrenceId.parse(entry.occurrenceId).first
                val item = names.items[id]
                TimeLogRow(
                    date = date,
                    item = item?.title ?: NO_NAME,
                    kind = item?.kind?.lowercase().orEmpty(),
                    project = projectOf(id, names.items)?.let { names.projects[it] }.orEmpty(),
                    parentTask = item?.parentId?.let { names.items[it]?.title ?: NO_NAME }.orEmpty(),
                    start = entry.startedAt.takeUnless { entry.manual },
                    end = entry.endedAt.takeUnless { entry.manual },
                    minutes = minutes.getValue(entry.id),
                    manual = entry.manual,
                )
            }
    }

    /**
     * Whole minutes per entry, such that the rows of a day add up to the day's total in Stats, which drops the seconds
     * of the day's sum and not of each entry. An entry gets its own whole minutes, and one more when the seconds left
     * over so far that day make up a minute. The entries of an item are counted next to each other, so that its rows
     * stay within a minute of its own time on each day.
     */
    private fun minutesByEntry(
        counted: List<Pair<LocalDate, TimeEntry>>,
        now: Instant,
    ): Map<String, Long> {
        val minutes = HashMap<String, Long>()
        counted.groupBy({ it.first }, { it.second }).values.forEach { day ->
            var sum = Duration.ZERO
            day
                .sortedWith(compareBy({ OccurrenceId.parse(it.occurrenceId).first }, { it.startedAt }, { it.id }))
                .forEach { entry ->
                    val before = sum.inWholeMinutes
                    sum += entry.duration(now)
                    minutes[entry.id] = sum.inWholeMinutes - before
                }
        }
        return minutes
    }

    /** The project of the item, or of the nearest parent that has one (a subtask has none of its own). */
    private fun projectOf(
        id: String,
        items: Map<String, ExportItem>,
    ): String? {
        val seen = mutableSetOf<String>() // a merge can leave a parent cycle
        var next: String? = id
        while (next != null && seen.add(next)) {
            val item = items[next] ?: return null
            if (item.projectId != null) return item.projectId
            next = item.parentId
        }
        return null
    }
}
