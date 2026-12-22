package com.kyle.planner.ui.model

import com.kyle.planner.domain.Recurrence
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate

/** The repeat editor's state: a kind, the chosen weekdays and the typed N. */
data class RepeatDraft(
    val kind: RepeatKind = RepeatKind.NONE,
    val weekdays: Set<DayOfWeek> = emptySet(),
    val n: String = "2",
) {
    /** What is wrong with the input, or null when it can be saved. */
    fun problem(): String? {
        val count = n.trim().toIntOrNull()
        return when (kind) {
            RepeatKind.WEEKDAYS -> if (weekdays.isEmpty()) "Pick at least one weekday" else null
            RepeatKind.EVERY_N_DAYS ->
                if (count == null || count !in 1..MAX_EVERY) "Enter a number of days from 1 to $MAX_EVERY" else null
            RepeatKind.TIMES_PER_WEEK ->
                if (count == null || count !in 1..WEEK) "Enter how many times per week, 1 to $WEEK" else null
            RepeatKind.NONE, RepeatKind.DAILY -> null
        }
    }

    /** The rule this draft stands for, anchored at [anchor] for "every N days"; null for "Once". */
    fun rule(anchor: LocalDate): Recurrence? {
        val count = n.trim().toIntOrNull() ?: 1
        return when (kind) {
            RepeatKind.WEEKDAYS -> Recurrence.Weekdays(weekdays)
            RepeatKind.EVERY_N_DAYS -> Recurrence.EveryNDays(count, anchor)
            RepeatKind.TIMES_PER_WEEK -> Recurrence.TimesPerWeek(count)
            RepeatKind.NONE -> null
            RepeatKind.DAILY -> Recurrence.Daily
        }
    }

    companion object {
        private const val MAX_EVERY = 365
        private const val WEEK = 7

        fun of(rule: Recurrence?): RepeatDraft =
            when (rule) {
                null -> RepeatDraft()
                Recurrence.Daily -> RepeatDraft(RepeatKind.DAILY)
                is Recurrence.Weekdays -> RepeatDraft(RepeatKind.WEEKDAYS, rule.days)
                is Recurrence.EveryNDays -> RepeatDraft(RepeatKind.EVERY_N_DAYS, n = rule.n.toString())
                is Recurrence.TimesPerWeek -> RepeatDraft(RepeatKind.TIMES_PER_WEEK, n = rule.n.toString())
            }
    }
}
