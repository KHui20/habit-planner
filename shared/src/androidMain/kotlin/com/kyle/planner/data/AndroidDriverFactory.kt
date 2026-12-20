package com.kyle.planner.data

import android.content.Context
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.kyle.planner.db.PlannerDatabase

/** SQLite database in the app's private storage; the driver creates or migrates the schema on open. */
class AndroidDriverFactory(
    private val context: Context,
    private val name: String = DB_FILE_NAME,
) : DriverFactory {
    override fun create(): SqlDriver = AndroidSqliteDriver(PlannerDatabase.Schema, context, name)

    companion object {
        const val DB_FILE_NAME = "planner.db"
    }
}
