package com.kyle.planner.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.kyle.planner.db.PlannerDatabase
import java.io.File

/**
 * SQLite database in the app's private storage. The driver creates or migrates the schema when it first opens the file;
 * [MigrationGuard] copies the file to `<name>.bak-v<old>` before that and restores it if the migration throws (D24).
 */
class AndroidDriverFactory internal constructor(
    private val file: DatabaseFile,
    private val readVersion: () -> Long,
    private val open: () -> SqlDriver,
) : DriverFactory {
    constructor(context: Context, name: String = DB_FILE_NAME) : this(
        fileBackedDatabase(context.getDatabasePath(name).path),
        { storedVersion(context.getDatabasePath(name)) },
        { openAndMigrate(context, name) },
    )

    override fun create(): SqlDriver = MigrationGuard(file).open(readVersion(), PlannerDatabase.Schema.version, open)

    companion object {
        const val DB_FILE_NAME = "planner.db"

        /** `PRAGMA user_version` of an existing file read without migrating it; 0 for a missing or empty file. */
        private fun storedVersion(path: File): Long {
            if (!path.exists() || path.length() == 0L) return 0L
            return SQLiteDatabase.openDatabase(path.path, null, SQLiteDatabase.OPEN_READONLY).use { it.version.toLong() }
        }

        /** Opens the file and forces the first query, because the driver would otherwise migrate lazily on first use. */
        @Suppress("TooGenericExceptionCaught") // close the half-open driver on any failure, then rethrow it unchanged
        private fun openAndMigrate(
            context: Context,
            name: String,
        ): SqlDriver {
            val driver = AndroidSqliteDriver(PlannerDatabase.Schema, context, name)
            try {
                driver.executeQuery(null, "PRAGMA user_version", { cursor -> QueryResult.Value(cursor.next().value) }, 0)
            } catch (failure: Exception) {
                driver.close()
                throw failure
            }
            return driver
        }
    }
}
