package com.kyle.planner.data

import com.kyle.planner.db.PlannerDatabase
import com.kyle.planner.domain.OccurrenceId
import com.kyle.planner.sync.DELETED_FIELD
import com.kyle.planner.sync.Hlc
import kotlin.time.Duration.Companion.days

/** How long a deleted row stays in the trash (D25). */
const val TRASH_DAYS = 30

private val RETENTION_MS = TRASH_DAYS.days.inWholeMilliseconds

/** 2026-01-01T00:00Z. The app did not exist before it, so an earlier delete time is a broken timestamp. */
private const val EARLIEST_DELETE_MS = 1_767_225_600_000L

/** A clock this far past the last write is taken to be wrong (or the app unused for a year): nothing is erased. */
private val MAX_CLOCK_JUMP_MS = 365.days.inWholeMilliseconds

/** What one purge erased: row ids only, never content. */
data class PurgeResult(
    val items: Set<String> = emptySet(),
    val projects: Set<String> = emptySet(),
    val occurrences: Set<String> = emptySet(),
    val schedules: Set<String> = emptySet(),
)

/**
 * The only code that really erases user data (D25, D55). Run it inside one writer transaction.
 *
 * A project or item row is erased only if **all** of these hold; anything unknown or odd keeps it:
 * - its `deleted` column is set, and the `field_clock` of that field says "true" with a readable time at least
 *   [TRASH_DAYS] days before now (a restore writes a new "false" clock, a later delete a new "true" one, so only the
 *   latest delete counts);
 * - nothing that stays points to it: an item keeps its row while any child stays, a project while any item of it stays;
 * - no timer is running on it (only a sync could leave one).
 *
 * With an erased item go its occurrences and schedules, and the change log and clocks of all erased rows.
 * **Time entries are never erased**: their `occurrence_id` carries item and day, which is all the totals need (D45).
 * Tombstones of single occurrences, schedules and time entries of items that stay are not part of the trash.
 *
 * Nothing at all is erased while another device is known (a peer cursor, or a change from another device): there is
 * no sync yet, so no peer can be shown to have the delete. Nor when now is more than a year after the last write.
 */
internal class TrashPurge(
    private val db: PlannerDatabase,
) {
    fun run(nowMs: Long): PurgeResult {
        if (hasPeers() || clockLooksWrong(nowMs)) return PurgeResult()
        val clocks =
            db.fieldClockQueries
                .selectByField(DELETED_FIELD)
                .executeAsList()
                .filter { it.value_json == "true" && expired(it.hlc, nowMs) }
                .mapTo(mutableSetOf()) { it.entity to it.entity_id }
        val items = db.itemQueries.selectAll().executeAsList()
        val timed = runningItemIds()
        val gone =
            items
                .filter { it.deleted && it.id !in timed && (ItemSpec.entity to it.id) in clocks }
                .mapTo(mutableSetOf()) { it.id }
        // From the bottom up: a row whose child stays, stays too.
        do {
            val parentsOfKept = items.filter { it.id !in gone }.mapNotNullTo(mutableSetOf()) { it.parent_id }
        } while (gone.removeAll(parentsOfKept))
        val usedProjects = items.filter { it.id !in gone }.mapNotNullTo(mutableSetOf()) { it.project_id }
        val projects =
            db.projectQueries
                .selectAll()
                .executeAsList()
                .filter { it.deleted && it.id !in usedProjects && (ProjectSpec.entity to it.id) in clocks }
                .mapTo(mutableSetOf()) { it.id }
        return erase(gone, projects)
    }

    private fun erase(
        items: Set<String>,
        projects: Set<String>,
    ): PurgeResult {
        val occurrences = mutableSetOf<String>()
        val schedules = mutableSetOf<String>()
        items.forEach { id ->
            occurrences += db.occurrenceQueries.selectIdsOfItem(id).executeAsList()
            schedules += db.scheduleQueries.selectIdsOfItem(id).executeAsList()
            db.occurrenceQueries.purgeOfItem(id)
            db.scheduleQueries.purgeOfItem(id)
            db.itemQueries.purge(id)
        }
        projects.forEach { db.projectQueries.purge(it) }
        forget(ItemSpec.entity, items)
        forget(ProjectSpec.entity, projects)
        forget(OccurrenceSpec.entity, occurrences)
        forget(ScheduleSpec.entity, schedules)
        return PurgeResult(items, projects, occurrences, schedules)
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
