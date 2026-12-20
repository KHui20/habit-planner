package com.kyle.planner.data

import com.kyle.planner.db.SettingsQueries
import com.kyle.planner.domain.Settings

class SettingsWrites(
    private val scope: Writer.WriteScope,
    private val queries: SettingsQueries,
) {
    fun update(transform: (Settings) -> Settings): Settings {
        val current = queries.selectById(SettingsSpec.SINGLETON_ID).executeAsOneOrNull()?.toDomain() ?: Settings()
        val next = transform(current)
        if (current.validationError() == null) next.validationError()?.let { throw IllegalArgumentException(it) }
        scope.putChanged(SettingsSpec, SettingsSpec.SINGLETON_ID, current.toFields(), next.toFields())
        return next
    }
}
