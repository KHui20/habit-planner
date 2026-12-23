package com.kyle.planner.ui.model

import com.kyle.planner.data.Planner
import com.kyle.planner.domain.time.SystemTimeZoneProvider
import com.kyle.planner.domain.time.TimeZoneProvider
import com.kyle.planner.planning.Planning

/** What the UI is given: the data-layer root, the device zone, and the planning services built over it. */
class AppEnv(
    val planner: Planner,
    val deviceZone: TimeZoneProvider = SystemTimeZoneProvider,
    val devicePrefs: DevicePrefs = InMemoryDevicePrefs(),
) {
    val planning: Planning = Planning(planner)
}
