package com.kyle.planner.ui

import com.kyle.planner.planning.CalendarLine
import com.kyle.planner.planning.DayLine
import com.kyle.planner.planning.Timeline
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

// Drags that change a time. For a repeating item they ask which days (D70); Cancel writes nothing, so the line is back.

private fun CalendarLine.target() = SeriesTarget(item.id, item.title, occurrence.date)

/** A drag in the list. One that gives a repeating item another start asks; a mere reorder does not. */
internal suspend fun moveInList(
    host: DayHost,
    date: LocalDate,
    line: DayLine,
    to: Int,
) {
    val planning = host.env.planning
    val id = line.item.id
    val start = if (line.repeats && line.start != null) planning.seriesEdits.startAfterMove(id, date, to) else null
    if (start == null) {
        planning.timeline.moveTo(id, date, to)
    } else {
        val target = SeriesTarget(id, line.item.title, date)
        askTime(host.env, host.actions, target, line.start to line.minutes, start to line.minutes) {
            Timeline.moveTo(it, date, id, to)
        }
    }
}

/** A block dropped on another time of its own day. */
internal fun askRetime(
    host: DayHost,
    line: CalendarLine,
    start: LocalTime,
    minutes: Int?,
) {
    val old = line.occurrence.plannedStart to line.occurrence.plannedMinutes
    askTime(host.env, host.actions, line.target(), old, start to minutes)
}

/** The end of a block dragged to a new length. */
internal fun resizeLine(
    host: DayHost,
    line: CalendarLine,
    minutes: Int,
) {
    val date = line.occurrence.date
    val id = line.item.id
    if (line.repeats) {
        val start = line.occurrence.plannedStart
        askTime(host.env, host.actions, line.target(), start to line.occurrence.plannedMinutes, start to minutes) {
            Timeline.resize(it, date, id, minutes)
        }
    } else {
        host.actions.run {
            host.env.planning.timeline
                .resize(id, date, minutes)
        }
    }
}
