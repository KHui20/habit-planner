package com.kyle.planner.data

import app.cash.sqldelight.db.SqlDriver

fun interface DriverFactory {
    fun create(): SqlDriver
}
