package com.kyle.planner.ui.model

import kotlinx.datetime.LocalTime

/** Parsing of typed values: times as "7:30", "0730" or "730", minutes as 1 to 1440. */
object Input {
    private const val MAX_DIGITS = 4
    private const val MAX_HOUR = 23
    private const val MAX_MINUTE = 59
    private const val MAX_MINUTES = 1440
    private const val MINUTE_DIGITS = 2

    fun parseTime(text: String): LocalTime? {
        val digits = text.trim().replace(":", "").replace(".", "")
        if (digits.length !in 1..MAX_DIGITS || !digits.all { it.isDigit() }) return null
        val h = if (digits.length <= MINUTE_DIGITS) digits.toInt() else digits.dropLast(MINUTE_DIGITS).toInt()
        val m = if (digits.length <= MINUTE_DIGITS) 0 else digits.takeLast(MINUTE_DIGITS).toInt()
        return if (h in 0..MAX_HOUR && m in 0..MAX_MINUTE) LocalTime(h, m) else null
    }

    fun parseMinutes(text: String): Int? = text.trim().toIntOrNull()?.takeIf { it in 1..MAX_MINUTES }
}
