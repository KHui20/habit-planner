package com.kyle.planner.data.repo

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.kyle.planner.data.ItemSpec
import com.kyle.planner.data.Writer
import com.kyle.planner.data.liveDescendantIds
import com.kyle.planner.data.toDomain
import com.kyle.planner.db.PlannerDatabase
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemTree
import com.kyle.planner.sync.Hlc
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

class ItemRepo(
    private val db: PlannerDatabase,
    private val writer: Writer,
    private val context: CoroutineContext,
) {
    /** Live items, with any parent cycle from a merge broken at read time. */
    fun observeAll(): Flow<List<Item>> =
        db.itemQueries
            .selectLive()
            .asFlow()
            .map { withContext(context) { loadDisplayTree() } }

    /**
     * The title of every item there is a row of, deleted ones and purge stubs included: logged time stays in Stats
     * after its item is gone (D45), and is shown under its name (D57).
     */
    fun observeTitles(): Flow<Map<String, String>> =
        db.itemQueries
            .selectAll()
            .asFlow()
            .mapToList(context)
            .map { rows -> rows.associate { it.id to it.title } }

    fun observeChildren(parentId: String): Flow<List<Item>> = observeAll().map { all -> all.filter { it.parentId == parentId } }

    fun observeByProject(projectId: String): Flow<List<Item>> = observeAll().map { all -> all.filter { it.projectId == projectId } }

    suspend fun get(id: String): Item? =
        withContext(context) {
            db.itemQueries
                .selectById(id)
                .executeAsOneOrNull()
                ?.toDomain()
                ?.takeUnless { it.deleted }
        }

    suspend fun descendantCount(id: String): Int = withContext(context) { liveDescendantIds(db.itemQueries, id).size }

    suspend fun create(item: Item) {
        writer.write { it.items.create(item) }
    }

    suspend fun update(
        id: String,
        transform: (Item) -> Item,
    ): Item? = writer.write { it.items.update(id, transform) }

    suspend fun delete(id: String) {
        writer.write { it.items.delete(id) }
    }

    internal fun loadDisplayTree(): List<Item> =
        ItemTree.breakParentCycles(
            db.itemQueries
                .selectLive()
                .executeAsList()
                .map { it.toDomain() },
        ) { id ->
            db.fieldClockQueries
                .select(ItemSpec.entity, id, ItemSpec.parentId.field)
                .executeAsOneOrNull()
                ?.let { Hlc.decode(it.hlc) }
        }
}
