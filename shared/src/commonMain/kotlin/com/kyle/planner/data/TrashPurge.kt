package com.kyle.planner.data

import com.kyle.planner.db.PlannerDatabase
import com.kyle.planner.domain.OccurrenceId
import com.kyle.planner.sync.DELETED_FIELD
import com.kyle.planner.sync.Hlc
import kotlin.time.Duration.Companion.days
import com.kyle.planner.db.Item as ItemRow

/** How long a deleted row stays in the trash (D25). */
const val TRASH_DAYS = 30

private val RETENTION_MS = TRASH_DAYS.days.inWholeMilliseconds

/** 2026-01-01T00:00Z. The app did not exist before it, so an earlier delete time is a broken timestamp. */
private const val EARLIEST_DELETE_MS = 1_767_225_600_000L

/**
 * The mark of a stub (D57): a `field_clock` row of this field, which is no field of any entity, so no change can carry
 * it. A stub keeps its `deleted` column and clock; the mark hides it from the trash, Restore and the import.
 */
private const val ERASED_FIELD = "erased"

/** A clock this far past the last write is taken to be wrong (or the app unused for a year): nothing is erased. */
private val MAX_CLOCK_JUMP_MS = 365.days.inWholeMilliseconds

/** The stubs the purge has left (see [TrashPurge]): to everything but the totals they are gone. */
data class Stubs(
    val items: Set<String>,
    val projects: Set<String>,
)

internal fun PlannerDatabase.stubs(): Stubs {
    val marks = fieldClockQueries.selectByField(ERASED_FIELD).executeAsList()

    fun ids(entity: String) = marks.filter { it.entity == entity }.mapTo(mutableSetOf()) { it.entity_id }
    return Stubs(ids(ItemSpec.entity), ids(ProjectSpec.entity))
}

/** What one purge did: row ids only, never content. */
data class PurgeResult(
    val items: Set<String> = emptySet(),
    val projects: Set<String> = emptySet(),
    val occurrences: Set<String> = emptySet(),
    val schedules: Set<String> = emptySet(),
    /** Rows with (or holding) logged time, scrubbed down to a stub instead of erased (D57). */
    val stubbedItems: Set<String> = emptySet(),
    val stubbedProjects: Set<String> = emptySet(),
)

/**
 * The only code that really erases user data (D25, D55, D57). Run it inside one writer transaction.
 *
 * A project or item row is due only if **all** of these hold; anything unknown or odd keeps it as it is:
 * - its `deleted` column is set, and the `field_clock` of that field says "true" with a readable time at least
 *   [TRASH_DAYS] days before now (a restore writes a new "false" clock, a later delete a new "true" one, so only the
 *   latest delete counts);
 * - nothing that stays whole points to it: an item while any child does, a project while any item of it does;
 * - no timer is running on it (only a sync could leave one).
 *
 * A due item with logged time, or holding a stub, becomes a **stub**: title, kind, project and parent stay, so that
 * Stats and the export can name it (D57); so does the name of a due project that a stub belongs to. Every other due
 * row is erased. Either way the occurrences and schedules of a due item go, with the change log and clocks of the
 * rows (a stub keeps only the clock of its delete). A stub is never touched again.
 * **Time entries are never erased**: their `occurrence_id` carries item and day, which is all the totals need (D45).
 * Tombstones of single occurrences, schedules and time entries of items that stay are not part of the trash.
 *
 * Nothing at all is done while another device is known (a peer cursor, or a change from another device): there is
 * no sync yet, so no peer can be shown to have the delete. Nor when now is more than a year after the last write.
 */
internal class TrashPurge(
    private val db: PlannerDatabase,
) {
    fun run(nowMs: Long): PurgeResult {
        if (hasPeers() || clockLooksWrong(nowMs)) return PurgeResult()
        val due =
            db.fieldClockQueries
                .selectByField(DELETED_FIELD)
                .executeAsList()
                .filter { it.value_json == "true" && expired(it.hlc, nowMs) }
                .mapTo(mutableSetOf()) { it.entity to it.entity_id }
        val stubs = db.stubs()
        val items = db.itemQueries.selectAll().executeAsList()
        val timed = runningItemIds()
        val going =
            items
                .filter { it.deleted && it.id !in stubs.items && it.id !in timed && (ItemSpec.entity to it.id) in due }
                .mapTo(mutableSetOf()) { it.id }
        // From the bottom up: a row whose child stays whole, stays whole too.
        do {
            val held = items.filter { it.id !in going && it.id !in stubs.items }.mapNotNullTo(mutableSetOf()) { it.parent_id }
        } while (going.removeAll(held))
        val stubbed = stubsAmong(items, going, stubs.items)
        val erased = going - stubbed

        val kept = items.filter { it.id !in erased }
        val (stubRows, wholeRows) = kept.partition { it.id in stubbed || it.id in stubs.items }
        val usedByWhole = wholeRows.mapNotNullTo(mutableSetOf()) { it.project_id }
        val usedByStubs = stubRows.mapNotNullTo(mutableSetOf()) { it.project_id }
        val (stubbedProjects, erasedProjects) =
            db.projectQueries
                .selectAll()
                .executeAsList()
                .filter { it.deleted && it.id !in stubs.projects && it.id !in usedByWhole && (ProjectSpec.entity to it.id) in due }
                .map { it.id }
                .partition { it in usedByStubs }
        return erase(erased, erasedProjects.toSet(), stubbed, stubbedProjects.toSet())
    }

    /** Of the items [going], those with logged time, and every parent of a stub, new or [old]. */
    private fun stubsAmong(
        items: List<ItemRow>,
        going: Set<String>,
        old: Set<String>,
    ): Set<String> {
        val logged =
            db.timeEntryQueries
                .selectLoggedItemIds()
                .executeAsList()
                .mapNotNullTo(mutableSetOf()) { it.substr }
        val stubbed = going.filterTo(mutableSetOf()) { it in logged }
        do {
            val parents =
                items
                    .filter { it.id in stubbed || it.id in old }
                    .mapNotNull { it.parent_id }
                    .filter { it in going }
        } while (stubbed.addAll(parents))
        return stubbed
    }

    private fun erase(
        items: Set<String>,
        projects: Set<String>,
        stubbedItems: Set<String>,
        stubbedProjects: Set<String>,
    ): PurgeResult {
        val occurrences = mutableSetOf<String>()
        val schedules = mutableSetOf<String>()
        (items + stubbedItems).forEach { id ->
            occurrences += db.occurrenceQueries.selectIdsOfItem(id).executeAsList()
            schedules += db.scheduleQueries.selectIdsOfItem(id).executeAsList()
            db.occurrenceQueries.purgeOfItem(id)
            db.scheduleQueries.purgeOfItem(id)
        }
        items.forEach { db.itemQueries.purge(it) }
        projects.forEach { db.projectQueries.purge(it) }
        stubbedItems.forEach {
            db.itemQueries.scrub(it)
            markStub(ItemSpec.entity, it)
        }
        stubbedProjects.forEach {
            db.projectQueries.scrub(it)
            markStub(ProjectSpec.entity, it)
        }
        forget(ItemSpec.entity, items)
        forget(ProjectSpec.entity, projects)
        forget(OccurrenceSpec.entity, occurrences)
        forget(ScheduleSpec.entity, schedules)
        return PurgeResult(items, projects, occurrences, schedules, stubbedItems, stubbedProjects)
    }

    /** Drops the history of a new stub (it holds what was scrubbed) but the delete, and marks it. */
    private fun markStub(
        entity: String,
        id: String,
    ) {
        val delete = db.fieldClockQueries.select(entity, id, DELETED_FIELD).executeAsOne()
        forget(entity, setOf(id))
        db.fieldClockQueries.upsert(entity, id, DELETED_FIELD, delete.hlc, delete.change_id, delete.value_json)
        db.fieldClockQueries.upsert(entity, id, ERASED_FIELD, delete.hlc, delete.change_id, "true")
    }

    private fun forget(
        entity: String,
        ids: Set<String>,
    ) {
        ids.forEach {
            db.changeLogQueries.deleteEntity(entity, it)
            db.fieldClockQueries.deleteEntity(entity, it)
        }
    }

    private fun hasPeers(): Boolean {
        val device =
            db.metaQueries
                .select()
                .executeAsOne()
                .device_id
        return db.metaQueries.cursorCount().executeAsOne() > 0 || db.changeLogQueries.hasOtherDevice(device).executeAsOne()
    }

    private fun clockLooksWrong(nowMs: Long): Boolean {
        val last =
            db.metaQueries
                .select()
                .executeAsOne()
                .last_hlc ?: return false
        val wall = wallOf(last) ?: return true
        return wall >= EARLIEST_DELETE_MS && nowMs - wall > MAX_CLOCK_JUMP_MS
    }

    private fun expired(
        hlc: String,
        nowMs: Long,
    ): Boolean {
        val wall = wallOf(hlc) ?: return false
        return wall >= EARLIEST_DELETE_MS && nowMs - wall >= RETENTION_MS
    }

    private fun wallOf(hlc: String): Long? = runCatching { Hlc.decode(hlc).wallMs }.getOrNull()

    private fun runningItemIds(): Set<String> =
        db.timeEntryQueries
            .selectRunningRaw()
            .executeAsList()
            .mapNotNullTo(mutableSetOf()) { entry -> entry.occurrence_id?.let { OccurrenceId.parseOrNull(it)?.first } }
}
