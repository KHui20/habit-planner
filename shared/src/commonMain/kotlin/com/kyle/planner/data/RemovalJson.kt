package com.kyle.planner.data

import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.OccurrenceId
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Pinned
import com.kyle.planner.domain.SeriesValues
import com.kyle.planner.sync.Hlc
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.time.Instant

/**
 * The mark of a removed line: a `field_clock` entry (and change-log row) of this field on the occurrence, which is no
 * column. A delete writes it, and its clock dates it. Undo and Redo put it back as it was, and so does a Restore that
 * has to point it at another schedule: then it carries the date of the delete itself ([RemovedMark.since]).
 */
internal const val REMOVED_FIELD = "removed"

/** The mark of a line that a move put where one had been removed: what was there, for "Undo move". */
internal const val COVERED_FIELD = "covered"

/** A schedule as "this and following" found it: [end] it had, and whether the delete [deleted] it whole. */
internal data class CutSchedule(
    val id: String,
    val end: LocalDate?,
    val deleted: Boolean,
)

/**
 * What a removal took. [virtual]: there was no stored line. [from]: the day "this and following" was chosen on; the
 * line of that day also holds the [schedules] it ended.
 */
internal data class RemovedMark(
    val virtual: Boolean,
    val from: LocalDate? = null,
    val schedules: List<CutSchedule> = emptyList(),
    val since: Long? = null,
) {
    fun encode(): JsonObject =
        buildJsonObject {
            put("virtual", virtual)
            put("from", from?.toString())
            since?.let { put("since", it) }
            put(
                "schedules",
                buildJsonArray {
                    schedules.forEach {
                        addJsonObject {
                            put("id", it.id)
                            put("end", it.end?.toString())
                            put("deleted", it.deleted)
                        }
                    }
                },
            )
        }

    companion object {
        /** Null if [json] is not a mark. */
        fun decodeOrNull(json: JsonElement): RemovedMark? {
            val mark = json as? JsonObject ?: return null
            val virtual = mark.flag("virtual") ?: return null
            val schedules =
                (mark["schedules"] as? JsonArray).orEmpty().mapNotNull { element ->
                    val cut = element as? JsonObject
                    val id = cut?.text("id")
                    val deleted = cut?.flag("deleted")
                    if (id == null || deleted == null) null else CutSchedule(id, cut.date("end"), deleted)
                }
            return RemovedMark(virtual, mark.date("from"), schedules, (mark["since"] as? JsonPrimitive)?.longOrNull)
        }

        /** [json] with the date of the delete written into it, from its [clock] unless it says already. */
        fun dated(
            json: JsonElement,
            clock: String,
        ): JsonElement {
            val wall = runCatching { Hlc.decode(clock).wallMs }.getOrNull()
            return if (json !is JsonObject || "since" in json || wall == null) json else JsonObject(json + ("since" to JsonPrimitive(wall)))
        }
    }
}

/** A removed line that the move from [from] wrote over. */
internal data class CoveredLine(
    val from: LocalDate,
    val line: Occurrence,
) {
    fun encode(): JsonObject =
        buildJsonObject {
            put("from", from.toString())
            put("status", line.status.name)
            put("start", line.plannedStart?.toString())
            put("minutes", line.plannedMinutes)
            put("offset", line.startDayOffset)
            put("sortKey", line.sortKey)
            put("completedAt", line.completedAt?.toEpochMilliseconds())
            // the one-day values, as the columns hold them
            line.values.title?.let { put("title", it) }
            line.values.notes?.let { put("notes", it) }
            line.values.reminder?.let { put("reminder", it.value ?: NONE_NUMBER) }
            line.values.target?.let { put("target", it.value ?: NONE_NUMBER) }
        }

    companion object {
        /** The removed line of the occurrence [id], or null if [json] is not one. */
        fun decodeOrNull(
            id: String,
            json: JsonElement,
        ): CoveredLine? {
            val covered = json as? JsonObject
            val from = covered?.date("from")
            val status = OccurrenceStatus.entries.firstOrNull { it.name == covered?.text("status") }
            if (covered == null || from == null || status == null) return null
            val (itemId, date) = OccurrenceId.parse(id)
            val line =
                Occurrence(
                    itemId = itemId,
                    date = date,
                    status = status,
                    movedTo = date,
                    plannedStart = covered.text("start")?.let { LocalTime.Formats.ISO.parseOrNull(it) },
                    plannedMinutes = covered.value("minutes")?.intOrNull,
                    startDayOffset = covered.value("offset")?.intOrNull ?: 0,
                    sortKey = covered.text("sortKey").orEmpty(),
                    completedAt = covered.value("completedAt")?.longOrNull?.let { Instant.fromEpochMilliseconds(it) },
                    values =
                        SeriesValues(
                            covered.text("title"),
                            covered.text("notes"),
                            reminder = covered.number("reminder"),
                            target = covered.number("target"),
                        ),
                )
            return CoveredLine(from, line)
        }
    }
}

private fun JsonObject.value(name: String): JsonPrimitive? = (this[name] as? JsonPrimitive)?.takeUnless { it == JsonNull }

private fun JsonObject.text(name: String): String? = value(name)?.takeIf { it.isString }?.content

private fun JsonObject.number(name: String): Pinned<Int>? = value(name)?.intOrNull?.let { number -> Pinned(number.takeIf { it >= 0 }) }

private fun JsonObject.flag(name: String): Boolean? = value(name)?.booleanOrNull

private fun JsonObject.date(name: String): LocalDate? = text(name)?.let { LocalDate.Formats.ISO.parseOrNull(it) }
