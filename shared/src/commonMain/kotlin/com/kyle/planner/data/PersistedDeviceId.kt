package com.kyle.planner.data

import com.kyle.planner.db.PlannerDatabase
import com.kyle.planner.domain.time.DeviceIdProvider
import com.kyle.planner.domain.time.IdGenerator

/** The device id stored in the meta row; created on first use. */
class PersistedDeviceId(
    private val db: PlannerDatabase,
    private val ids: IdGenerator,
) : DeviceIdProvider {
    override fun deviceId(): String {
        db.metaQueries.insertIfAbsent(ids.newId())
        return db.metaQueries
            .select()
            .executeAsOne()
            .device_id
    }
}
