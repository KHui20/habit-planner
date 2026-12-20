package com.kyle.planner.sync

import kotlinx.serialization.json.JsonElement

/** One field-level change: the unit of the change log and of merge (last writer wins per field). */
data class Change(
    val id: String,
    val deviceId: String,
    val hlc: Hlc,
    val key: FieldKey,
    val value: JsonElement,
) {
    init {
        require(deviceId == hlc.deviceId) { "change $id: deviceId $deviceId != hlc device ${hlc.deviceId}" }
    }
}
