package com.kyle.planner.data.repo

import app.cash.sqldelight.coroutines.asFlow
import com.kyle.planner.data.ItemSpec
import com.kyle.planner.data.ProjectSpec
import com.kyle.planner.data.PurgeResult
import com.kyle.planner.data.TrashIndex
import com.kyle.planner.data.TrashPurge
import com.kyle.planner.data.TrashRef
import com.kyle.planner.data.Writer
import com.kyle.planner.data.deletedSince
import com.kyle.planner.data.gone
import com.kyle.planner.data.toDomain
import com.kyle.planner.db.PlannerDatabase
import com.kyle.planner.sync.DELETED_FIELD
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/** What Restore did. */
sealed interface RestoreResult {
    /** [title] is back, [rows] rows in all (itself included). */
    data class Restored(
        val ref: TrashRef,
        val title: String,
        val rows: Int,
    ) : RestoreResult

    /** [title] was deleted later and holds it: that has to be restored first. */
    data class Blocked(
        val title: String,
    ) : RestoreResult

    /** It is not in the trash (any more). */
    data object Gone : RestoreResult
}

/**
 * The trash: deleted projects and items, Restore, and the purge of what is older than 30 days. What the purge left as a
 * stub (see [TrashPurge]) is no longer part of it.
 */
class TrashRepo(
    private val db: PlannerDatabase,
    private val writer: Writer,
    private val context: CoroutineContext,
) {
    fun observe(): Flow<TrashIndex> =
        combine(db.itemQueries.selectAll().asFlow(), db.projectQueries.selectAll().asFlow()) { _, _ -> }
            .map { withContext(context) { read() } }

    suspend fun index(): TrashIndex = withContext(context) { read() }

    /**
     * Brings back everything that was deleted together with [ref] (see [TrashIndex]), in one write. A running timer
     * that the delete stopped stays stopped.
     */
    suspend fun restore(ref: TrashRef): RestoreResult =
        writer.write { write ->
            val index = read()
            val group = index.rootOf(ref)?.let(index::group)
            when {
                group == null -> RestoreResult.Gone
                group.blockedBy != null -> RestoreResult.Blocked(group.blockedByTitle.orEmpty())
                else -> {
                    group.members.forEach { member ->
                        if (member.ref.isProject) {
                            write.projects.update(member.ref.id) { it.copy(deleted = false) }
                        } else {
                            write.items.update(member.ref.id) { it.copy(deleted = false) }
                        }
                    }
                    RestoreResult.Restored(group.root, index.title(group.root), group.members.size)
                }
            }
        }

    /** Erases what has been in the trash for 30 days or more (see [TrashPurge]); one transaction, safe to repeat. */
    suspend fun purge(): PurgeResult = writer.transact { TrashPurge(db).run(writer.now().toEpochMilliseconds()) }

    private fun read(): TrashIndex {
        val clocks =
            db.fieldClockQueries
                .selectByField(DELETED_FIELD)
                .executeAsList()
                .filter { it.entity == ItemSpec.entity || it.entity == ProjectSpec.entity }
                .associate { TrashRef(it.entity_id, it.entity == ProjectSpec.entity) to it.hlc }
        val since = db.deletedSince().mapKeys { (key, _) -> TrashRef(key.second, key.first == ProjectSpec.entity) }
        // neither a purged stub (D57) nor a row whose creation was undone is in the trash
        val gone = db.gone()
        return TrashIndex(
            db.itemQueries
                .selectAll()
                .executeAsList()
                .filter { it.id !in gone.items || !it.deleted }
                .map { it.toDomain() },
            db.projectQueries
                .selectAll()
                .executeAsList()
                .filter { it.id !in gone.projects || !it.deleted }
                .map { it.toDomain() },
            clocks,
            since,
        )
    }
}
