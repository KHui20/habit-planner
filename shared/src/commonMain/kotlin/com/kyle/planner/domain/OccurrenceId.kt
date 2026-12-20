package com.kyle.planner.domain

import kotlinx.datetime.LocalDate

/** Occurrence id = "itemId:yyyy-MM-dd" (D9): one line per item per day, even across devices. */
object OccurrenceId {
    private const val SEPARATOR = ':'

    fun of(
        itemId: String,
        date: LocalDate,
    ): String {
        require(SEPARATOR !in itemId) { "itemId must not contain ':'" }
        return "$itemId$SEPARATOR$date"
    }

    fun parse(id: String): Pair<String, LocalDate> = requireNotNull(parseOrNull(id)) { "not an occurrence id: $id" }

    fun parseOrNull(id: String): Pair<String, LocalDate>? {
        val at = id.lastIndexOf(SEPARATOR)
        val date = if (at > 0) LocalDate.Formats.ISO.parseOrNull(id.substring(at + 1)) else null
        return date?.let { id.substring(0, at) to it }
    }
}
