package com.kyle.planner.data

import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.OccurrenceId
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Pinned
import com.kyle.planner.domain.SeriesValues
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
 * column. It says which delete has taken the line. Whatever puts it back later (Undo, Redo, "Undo move") keeps the
 * date of the delete.
 */
internal const val REMOVED_FIELD = "removed"

/** The mark of a line that a move put where one had been removed: what was there, for "Undo move". */
internal const val COVERED_FIELD = "covered"

/**
 * The record of one "this and following": a `field_clock` entry (and change-log row) on the item, under this prefix
 * and an id of its own. It stands until Restore (or Undo) reverses the delete, whatever happens to the days it took:
 * the item added to the chosen day again, that line moved or deleted (D72).
 */
internal const val FOLLOWING_PREFIX = "following:"

/** A schedule as "this and following" found it: [end] it had, and whether the delete [deleted] it whole. */
internal data class CutSchedule(
    val id: String,
    val end: LocalDate?,
    val deleted: Boolean,
)

/**
 * What a removal took from one day, at [since]. [virtual]: there was no stored line. [from]: the day the
 * "this and following" that took it was chosen on, if one did.
 */
internal data class RemovedMark(
    val virtual: Boolean,
    val since: Long,
    val from: LocalDate? = null,
) {
    fun encode(): JsonObject =
        buildJsonObject {
            put("virtual", virtual)
            put("since", since)
            put("from", from?.toString())
        }

    companion object {
        /** Null if [json] is not a mark. */
        fun decodeOrNull(json: JsonElement): RemovedMark? {
            val mark = json as? JsonObject ?: return null
            val virtual = mark.flag("virtual")
            val since = mark.value("since")?.longOrNull
            if (virtual == null || since == null) return null
            return RemovedMark(virtual, since, mark.date("from"))
        }
    }
}

/**
 * One "this and following", chosen on [from] at [since]: the [schedules] it ended. [ended]: the repeat was set to
 * "Once" since, so Restore no longer brings it back.
 */
internal data class FollowingDelete(
    val id: String,
    val from: LocalDate,
    val since: Long,
    val schedules: List<CutSchedule>,
    val ended: Boolean = false,
) {
    fun encode(): JsonObject =
        buildJsonObject {
            put("from", from.toString())
            put("since", since)
            if (ended) put("ended", true)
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
        /** The record stored under [field], or null if it has been reversed. */
        fun decodeOrNull(
            field: String,
            json: JsonElement,
        ): FollowingDelete? {
            val record = json as? JsonObject ?: return null
            val from = record.date("from")
            val since = record.value("since")?.longOrNull
            if (from == null || since == null) return null
            val schedules =
                (record["schedules"] as? JsonArray).orEmpty().mapNotNull { element ->
                    val cut = element as? JsonObject
                    val id = cut?.text("id")
                    val deleted = cut?.flag("deleted")
                    if (id == null || deleted == null) null else CutSchedule(id, cut.date("end"), deleted)
                }
            return FollowingDelete(field.removePrefix(FOLLOWING_PREFIX), from, since, schedules, record.flag("ended") == true)
        }
    }
}

/** A removed line that the move from [from] wrote over, with the [mark] of its delete: "Undo move" puts both back. */
internal data class CoveredLine(
    val from: LocalDate,
    val line: Occurrence,
    val mark: RemovedMark? = null,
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
            mark?.let { put("mark", it.encode()) }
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
            return CoveredLine(from, line, covered["mark"]?.let { RemovedMark.decodeOrNull(it) })
        }
    }
}

private fun JsonObject.value(name: String): JsonPrimitive? = (this[name] as? JsonPrimitive)?.takeUnless { it == JsonNull }

private fun JsonObject.text(name: String): String? = value(name)?.takeIf { it.isString }?.content

private fun JsonObject.number(name: String): Pinned<Int>? = value(name)?.intOrNull?.let { number -> Pinned(number.takeIf { it >= 0 }) }

private fun JsonObject.flag(name: String): Boolean? = value(name)?.booleanOrNull

private fun JsonObject.date(name: String): LocalDate? = text(name)?.let { LocalDate.Formats.ISO.parseOrNull(it) }
