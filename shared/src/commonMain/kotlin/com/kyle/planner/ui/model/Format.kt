package com.kyle.planner.ui.model

import com.kyle.planner.domain.Recurrence
import com.kyle.planner.planning.Progress
import kotlinx.datetime.LocalTime
import kotlinx.datetime.isoDayNumber
import kotlin.time.Duration

private const val MINUTES_PER_DAY = 1440
private const val MINUTES_PER_HOUR = 60
private const val SECONDS_PER_MINUTE = 60

/** [t] moved forward by [minutes], wrapping at midnight. */
fun plusMinutes(
    t: LocalTime,
    minutes: Int,
): LocalTime {
    val total = (t.hour * MINUTES_PER_HOUR + t.minute + minutes).mod(MINUTES_PER_DAY)
    return LocalTime(total / MINUTES_PER_HOUR, total % MINUTES_PER_HOUR)
}

/** The " · +1 day" suffix for a line pushed past the end of the day. */
fun nextDay(offset: Int): String =
    when {
        offset <= 0 -> ""
        offset == 1 -> " · +1 day"
        else -> " · +$offset days"
    }

fun two(n: Int): String = n.toString().padStart(2, '0')

/** Text formats used on screens. */
object Format {
    const val DASH = "—"

    fun time(t: LocalTime): String = "${two(t.hour)}:${two(t.minute)}"

    /** "07:30–08:00" (with the "+1 day" suffix when pushed); null when there is no start. */
    fun timeRange(
        start: LocalTime?,
        minutes: Int?,
        dayOffset: Int = 0,
    ): String? {
        if (start == null) return null
        val end = minutes?.takeIf { it > 0 }?.let { "–" + time(plusMinutes(start, it)) } ?: ""
        return time(start) + end + nextDay(dayOffset)
    }

    /** Timer clock: "m:ss", or "h:mm:ss" from an hour on. */
    fun clock(d: Duration): String {
        val total = d.inWholeSeconds.coerceAtLeast(0L)
        val h = total / (MINUTES_PER_HOUR * SECONDS_PER_MINUTE)
        val m = (total / SECONDS_PER_MINUTE) % MINUTES_PER_HOUR
        val s = total % SECONDS_PER_MINUTE
        return if (h > 0) "$h:${two(m.toInt())}:${two(s.toInt())}" else "$m:${two(s.toInt())}"
    }

    fun minutes(m: Long): String {
        val h = m / MINUTES_PER_HOUR
        val rest = (m % MINUTES_PER_HOUR).toInt()
        return (if (h > 0) "$h h ${two(rest)}" else "$m") + " min"
    }

    /** "12/30 min" against a target, else the plain minutes; null when nothing is logged and there is no target. */
    fun logged(
        d: Duration,
        target: Int?,
    ): String? {
        val m = d.inWholeMinutes
        if (target != null && target > 0) return "$m/$target min"
        return if (m > 0) minutes(m) else null
    }

    fun progress(p: Progress?): String? = p?.let { "${it.done}/${it.total}" }

    fun percent(p: Int?): String = p?.let { "$it %" } ?: DASH

    fun priority(p: Int): String? = listOf(null, "Low", "Medium", "High").getOrNull(p)

    fun repeat(rule: Recurrence?): String =
        when (rule) {
            null -> "Once"
            Recurrence.Daily -> "Every day"
            is Recurrence.Weekdays -> rule.days.sortedBy { it.isoDayNumber }.joinToString(", ") { Dates.dayShort(it) }
            is Recurrence.EveryNDays -> if (rule.n == 1) "Every day" else "Every ${rule.n} days"
            is Recurrence.TimesPerWeek -> "${rule.n}× per week"
        }
}
