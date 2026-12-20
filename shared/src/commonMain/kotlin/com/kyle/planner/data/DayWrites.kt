package com.kyle.planner.data

import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonPrimitive

class DayWrites(
    private val scope: Writer.WriteScope,
) {
    fun setCascade(
        date: LocalDate,
        on: Boolean,
    ) {
        scope.put(DaySpec, date.toString(), mapOf(DaySpec.cascadeTimes to JsonPrimitive(on)))
    }
}
