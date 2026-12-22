package com.kyle.planner.ui.model

enum class RepeatKind(
    val label: String,
) {
    NONE("Once"),
    DAILY("Daily"),
    WEEKDAYS("Days of week"),
    EVERY_N_DAYS("Every N days"),
    TIMES_PER_WEEK("N per week"),
}
