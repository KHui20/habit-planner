package com.kyle.planner.planning

import com.kyle.planner.data.Planner
import com.kyle.planner.data.Tx
import com.kyle.planner.domain.Occurrence
import com.kyle.planner.importing.ImportService
import kotlinx.datetime.LocalDate
import kotlin.time.Instant

/** The planning services over one [Planner]; the UI talks to these, never to tables. */
class Planning(
    planner: Planner,
) {
    private val store = PlanningStore(planner)
    val days = DayService(planner, store)
    val timeline = TimelineService(planner, store)
    val backlog = BacklogService(planner, store)
    val copy = CopyService(planner, store)
    val stats = StatsService(planner, store)
    val timeLog = TimeLogService(planner, store)
    val importer = ImportService(planner)
    val export = ExportService(planner, store)
    val calendar = CalendarService(planner, store, days, timeline)
    val reminders = ReminderService(planner, store)
}

/** Writes [occurrence] over the stored row for its item and day. */
fun Tx.writeOccurrence(occurrence: Occurrence) {
    occurrences.update(occurrence.itemId, occurrence.date) { occurrence }
}

/** Places [created] on [date] through [Timeline.place] and writes the pushed lines and the new lines. */
fun Tx.createPlaced(
    data: PlanningData,
    date: LocalDate,
    created: List<Occurrence>,
): Placement {
    val placement = Timeline.place(data, date, created)
    placement.shifted.forEach { writeOccurrence(it) }
    placement.created.forEach { occurrences.create(it) }
    return placement
}

/** Applies an [UndoMove]: reopen the source line, remove the moved-to line (stopping its timers), settle pushed lines. */
fun Tx.applyUndo(
    data: PlanningData,
    undo: UndoMove,
    now: Instant,
) {
    writeOccurrence(undo.restored)
    undo.targetRemoval?.let {
        stopTimersOn(data, it.occurrence.id, now)
        remove(it)
    }
    undo.restores.forEach { writeOccurrence(it) }
}

/** Stops every running timer on [occurrenceId] at [now]. */
fun Tx.stopTimersOn(
    data: PlanningData,
    occurrenceId: String,
    now: Instant,
) {
    (data.entriesByOccurrence[occurrenceId] ?: emptyList())
        .filter { it.running }
        .forEach { timeEntries.stop(it.id, now) }
}

fun Tx.remove(removal: Removal) {
    when (removal) {
        is Removal.Skip -> writeOccurrence(removal.occurrence)
        is Removal.Tombstone -> occurrences.delete(removal.occurrence.itemId, removal.occurrence.date)
    }
}

/** Monday and Sunday of the ISO week of [date]. */
fun weekOf(date: LocalDate): Pair<LocalDate, LocalDate> = date.isoWeekStart() to date.isoWeekEnd()

/** The ISO-week window that spans every one of [dates]. */
fun windowOf(vararg dates: LocalDate): Pair<LocalDate, LocalDate> = dates.min().isoWeekStart() to dates.max().isoWeekEnd()
