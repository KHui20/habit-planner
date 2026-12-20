package com.kyle.planner.data

import com.kyle.planner.domain.PushedLine
import kotlinx.datetime.LocalTime
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/** JSON form of `occurrence.pushed`: `[{"item","from","fromDay","to","toDay","minutes"}]`. */
object PushedJson {
    fun encode(lines: List<PushedLine>): JsonArray =
        buildJsonArray {
            lines.forEach { p ->
                add(
                    buildJsonObject {
                        put("item", p.itemId)
                        put("from", p.start.toString())
                        put("fromDay", p.startDayOffset)
                        put("to", p.pushedStart.toString())
                        put("toDay", p.pushedDayOffset)
                        put("minutes", p.minutes)
                    },
                )
            }
        }

    /** The lines, or null if any element is malformed. */
    fun decodeOrNull(json: JsonElement): List<PushedLine>? {
        val lines = (json as? JsonArray)?.map { parse(it as? JsonObject) } ?: return null
        return if (null in lines) null else lines.filterNotNull()
    }

    fun decodeOrNull(text: String): List<PushedLine>? =
        try {
            decodeOrNull(Json.parseToJsonElement(text))
        } catch (_: SerializationException) {
            null
        }

    private fun parse(obj: JsonObject?): PushedLine? {
        val item = obj?.string("item")
        val from = obj?.time("from")
        val to = obj?.time("to")
        if (item == null || from == null || to == null) return null
        val fromDay = obj.day("fromDay")
        val toDay = obj.day("toDay")
        if (fromDay == null || toDay == null) return null
        return PushedLine(item, from, fromDay, to, toDay, obj.minutes())
    }

    private fun JsonObject.string(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.time(name: String): LocalTime? = string(name)?.let { LocalTime.Formats.ISO.parseOrNull(it) }

    private fun JsonObject.minutes(): Int? = (this["minutes"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull

    private fun JsonObject.day(name: String): Int? =
        (this[name] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull?.takeIf { it >= 0 }
}
