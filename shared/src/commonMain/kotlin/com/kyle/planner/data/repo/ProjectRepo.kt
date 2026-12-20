package com.kyle.planner.data.repo

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.kyle.planner.data.Writer
import com.kyle.planner.data.toDomain
import com.kyle.planner.db.PlannerDatabase
import com.kyle.planner.domain.Project
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

class ProjectRepo(
    private val db: PlannerDatabase,
    private val writer: Writer,
    private val context: CoroutineContext,
) {
    fun observeAll(): Flow<List<Project>> =
        db.projectQueries
            .selectLive()
            .asFlow()
            .mapToList(context)
            .map { rows -> rows.map { it.toDomain() } }

    suspend fun get(id: String): Project? =
        withContext(context) {
            db.projectQueries
                .selectById(id)
                .executeAsOneOrNull()
                ?.toDomain()
                ?.takeUnless { it.deleted }
        }

    suspend fun create(project: Project) {
        writer.write { it.projects.create(project) }
    }

    suspend fun update(
        id: String,
        transform: (Project) -> Project,
    ): Project? = writer.write { it.projects.update(id, transform) }

    suspend fun delete(id: String) {
        writer.write { it.projects.delete(id) }
    }
}
