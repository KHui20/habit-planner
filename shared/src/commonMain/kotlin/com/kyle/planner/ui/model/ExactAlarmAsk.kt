package com.kyle.planner.ui.model

/** What to do, on a start of the app, about the one-time prompt for "Alarms & reminders" (D58). */
enum class ExactAlarmAsk {
    /** Show the prompt; it counts as answered only once a choice is made. */
    ASK,

    /** The first start found exact alarms allowed: record that, so that the prompt never comes later. */
    SETTLE,

    /** Nothing: it was answered or settled before, or this device does not notify. */
    NOTHING,
    ;

    companion object {
        /** [exactAlarmsBlocked] is null where the app does not notify (desktop). */
        fun decide(
            answered: Boolean,
            exactAlarmsBlocked: Boolean?,
        ): ExactAlarmAsk =
            when {
                answered || exactAlarmsBlocked == null -> NOTHING
                exactAlarmsBlocked -> ASK
                else -> SETTLE
            }
    }
}
