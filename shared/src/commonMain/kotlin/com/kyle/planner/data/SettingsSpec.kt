package com.kyle.planner.data

object SettingsSpec : EntitySpec("settings", "settings") {
    const val SINGLETON_ID = "global"

    val dayStart = text("dayStart", accepts = isoTime)
    val cascadeDefault = boolean("cascadeDefault")
    val timeZone = text("timeZone", nullable = true)

    override fun acceptsId(entityId: String): Boolean = entityId == SINGLETON_ID
}
