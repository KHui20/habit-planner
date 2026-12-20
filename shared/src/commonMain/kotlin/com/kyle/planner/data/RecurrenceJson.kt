package com.kyle.planner.data

import com.kyle.planner.domain.Recurrence
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * JSON form of `schedule.rule`: `{"type":"daily"}`, `{"type":"weekdays","days":[1,3]}` (ISO day numbers),
 * `{"type":"everyNDays","n":2,"anchor":"2026-01-01"}`, `{"type":"timesPerWeek","n":3}`.
 */
object RecurrenceJson {
    private const val TYPE = "type"
    private const val DAILY = "daily"
    private const val WEEKDAYS = "weekdays"
    private const val EVERY_N_DAYS = "everyNDays"
    private const val TIMES_PER_WEEK = "timesPerWeek"
    private const val DAYS_PER_WEEK = 7
    private val ISO_DAYS = 1..DAYS_PER_WEEK

    fun encode(rule: Recurrence): JsonObject =
        buildJsonObject {
            when (rule) {
                Recurrence.Daily -> put(TYPE, DAILY)
                is Recurrence.Weekdays -> {
                    put(TYPE, WEEKDAYS)
                    putJsonArray("days") {
                        rule.days
                            .map { it.isoDayNumber }
                            .sorted()
                            .forEach { add(it) }
                    }
                }
                is Recurrence.EveryNDays -> {
                    put(TYPE, EVERY_N_DAYS)
                    put("n", rule.n)
                    put("anchor", rule.anchor.toString())
                }
                is Recurrence.TimesPerWeek -> {
                    put(TYPE, TIMES_PER_WEEK)
                    put("n", rule.n)
                }
            }
        }

    /** The rule, or null if it is malformed or fails [Recurrence.validationError]. */
    fun decodeOrNull(json: JsonElement): Recurrence? = parse(json as? JsonObject)?.takeIf { it.validationError() == null }

    fun decodeOrNull(text: String): Recurrence? =
        try {
            decodeOrNull(Json.parseToJsonElement(text))
        } catch (_: SerializationException) {
            null
        }

    private fun parse(obj: JsonObject?): Recurrence? =
        when (obj?.string(TYPE)) {
            DAILY -> Recurrence.Daily
            WEEKDAYS -> obj.days()?.let { Recurrence.Weekdays(it) }
            EVERY_N_DAYS -> {
                val n = obj.int("n")
                val anchor = obj.date("anchor")
                if (n != null && anchor != null) Recurrence.EveryNDays(n, anchor) else null
            }
            TIMES_PER_WEEK -> obj.int("n")?.let { Recurrence.TimesPerWeek(it) }
            else -> null
        }

    private fun JsonObject.string(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.int(name: String): Int? = (this[name] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull

    private fun JsonObject.date(name: String): LocalDate? = string(name)?.let { LocalDate.Formats.ISO.parseOrNull(it) }

    private fun JsonObject.days(): Set<DayOfWeek>? {
        val numbers = (this["days"] as? JsonArray)?.map { (it as? JsonPrimitive)?.intOrNull?.takeIf { n -> n in ISO_DAYS } }
        if (numbers == null || null in numbers) return null
        return numbers.map { DayOfWeek(checkNotNull(it)) }.toSet()
    }
}
