package com.kyle.planner.data.repo

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToOneOrNull
import com.kyle.planner.data.SettingsSpec
import com.kyle.planner.data.Writer
import com.kyle.planner.data.toDomain
import com.kyle.planner.db.PlannerDatabase
import com.kyle.planner.domain.Settings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

class SettingsRepo(
    private val db: PlannerDatabase,
    private val writer: Writer,
    private val context: CoroutineContext,
) {
    fun observe(): Flow<Settings> =
        db.settingsQueries
            .selectById(SettingsSpec.SINGLETON_ID)
            .asFlow()
            .mapToOneOrNull(context)
            .map { it?.toDomain() ?: Settings() }

    suspend fun get(): Settings =
        withContext(context) {
            db.settingsQueries
                .selectById(SettingsSpec.SINGLETON_ID)
                .executeAsOneOrNull()
                ?.toDomain() ?: Settings()
        }

    suspend fun update(transform: (Settings) -> Settings): Settings = writer.write { it.settings.update(transform) }
}
