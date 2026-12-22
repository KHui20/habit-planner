package com.kyle.planner.planning

import com.kyle.planner.data.Planner
import com.kyle.planner.domain.OccurrenceId
import com.kyle.planner.domain.TimeEntry
import kotlinx.datetime.LocalDate
import kotlin.time.Duration.Companion.minutes

/** Manual "Log time..." entries. */
class TimeLogService(
    private val planner: Planner,
    private val store: PlanningStore,
) {
    /** Logs [minutes] (1 to 1440) ending now on the line of [itemId] on [date]; refused for a MOVED line. */
    suspend fun logTime(
        itemId: String,
        date: LocalDate,
        minutes: Int,
    ): TimeEntry {
        require(minutes in 1..MAX_MANUAL_MINUTES) { "Enter 1 to $MAX_MANUAL_MINUTES minutes" }
        return planner.writer.write { write ->
            val (f, t) = weekOf(date)
            DayEdits.checkNotMoved(store.load(f, t), itemId, date)
            val now = planner.dayClock.now()
            TimeEntry(planner.ids.newId(), OccurrenceId.of(itemId, date), now - minutes.minutes, now, manual = true)
                .also { write.timeEntries.create(it) }
        }
    }

    companion object {
        const val MAX_MANUAL_MINUTES = 1440
    }
}
