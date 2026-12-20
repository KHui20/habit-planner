package com.kyle.planner.data

/** Per-day settings; the entity id is the ISO date. */
object DaySpec : EntitySpec("day", "day_setting") {
    val cascadeTimes = boolean("cascadeTimes")

    override fun acceptsId(entityId: String): Boolean = isoDate(entityId)
}
