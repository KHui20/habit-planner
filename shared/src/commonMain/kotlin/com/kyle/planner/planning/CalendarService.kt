package com.kyle.planner.planning

import com.kyle.planner.data.Planner
import com.kyle.planner.domain.OccurrenceStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.daysUntil

/** What a drag in the calendar did. */
sealed interface CalendarMove {
    /** Dropped where it was: nothing is written. */
    data object Unchanged : CalendarMove

    /** A new start on the same day. */
    data object Retimed : CalendarMove

    /** A move to another day (move-to-date), including its refusals. */
    data class ToDay(
        val result: MoveResult,
    ) : CalendarMove

    /** A skipped line is not dragged to another day. */
    data object Skipped : CalendarMove
}

/** The month and week views: one range read, and the drag that moves a line to another day or time. */
class CalendarService(
    private val planner: Planner,
    private val store: PlanningStore,
    private val days: DayService,
    private val timeline: TimelineService,
) {
    private val clock = planner.dayClock

    /**
     * The days `from`..`to` (at most [CalendarPlanner.MAX_DAYS]), re-emitted whenever what they show changes.
     * [withDeleted] also reads the lines of the items in the trash ("Show deleted").
     */
    fun observe(
        from: LocalDate,
        to: LocalDate,
        withDeleted: Boolean = false,
    ): Flow<CalendarRange> {
        check(from, to)
        return combine(store.observeRange(from, to), days.observeTodayDate()) { data, today -> data to today }
            .map { (data, today) ->
                val deleted = if (withDeleted) withContext(planner.context) { store.loadDeleted(from, to) } else null
                CalendarPlanner.range(data, from, to, today, deleted)
            }
    }

    suspend fun range(
        from: LocalDate,
        to: LocalDate,
    ): CalendarRange {
        check(from, to)
        return withContext(planner.context) {
            val data = store.loadRange(from, to)
            CalendarPlanner.range(data, from, to, clock.today(data.settings))
        }
    }

    /**
     * Drops the line of [itemId] on [from] onto [to]. [start] is the new start time, or null to keep the line's time
     * (or lack of one); [minutes] is the length it then has. The same day sets the time frame; another day is a move to
     * date, so cascade, one-per-day (D9) and Undo move apply as everywhere else.
     */
    suspend fun drop(
        itemId: String,
        from: LocalDate,
        to: LocalDate,
        start: LocalTime? = null,
        minutes: Int? = null,
    ): CalendarMove =
        when {
            from != to -> toDay(itemId, from, to, start?.let { TimeFrame(it, minutes) })
            start == null -> CalendarMove.Unchanged
            else -> {
                timeline.setTimeFrame(itemId, from, start, minutes)
                CalendarMove.Retimed
            }
        }

    private suspend fun toDay(
        itemId: String,
        from: LocalDate,
        to: LocalDate,
        frame: TimeFrame?,
    ): CalendarMove {
        val status =
            days
                .day(from)
                .lines
                .firstOrNull { it.item.id == itemId }
                ?.status
        return if (status == OccurrenceStatus.SKIPPED) {
            CalendarMove.Skipped
        } else {
            CalendarMove.ToDay(days.moveToDate(itemId, from, to, frame))
        }
    }

    private fun check(
        from: LocalDate,
        to: LocalDate,
    ) = require(from.daysUntil(to) in 0 until CalendarPlanner.MAX_DAYS) { "a calendar range is 1 to ${CalendarPlanner.MAX_DAYS} days" }
}
