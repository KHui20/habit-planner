package com.kyle.planner.planning

import com.kyle.planner.data.Planner
import com.kyle.planner.data.toDomainOrNull
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate

/** A finished export: what to call the file, what is in it, and how many entries that is. */
class ExportFile(
    val name: String,
    val bytes: ByteArray,
    val rows: Int,
)

/** Settings › Export time log. It only reads: nothing here writes to the database. */
class ExportService(
    private val planner: Planner,
    private val store: PlanningStore,
) {
    private val db = planner.db

    /** The time log of the days [from]..[to] as a CSV file; read and built off the calling thread. */
    suspend fun timeLog(
        from: LocalDate,
        to: LocalDate,
    ): ExportFile {
        require(from <= to) { "The end date is before the start date" }
        return withContext(planner.context) {
            val settings = store.settings()
            val entries =
                db.timeEntryQueries
                    .selectForTotals()
                    .executeAsList()
                    .mapNotNull { it.toDomainOrNull() }
            // every row, the deleted ones and the purge stubs included: their time is still counted (D45, D57)
            val items =
                db.itemQueries
                    .selectAll()
                    .executeAsList()
                    .associate { it.id to ExportItem(it.title, it.kind, it.project_id, it.parent_id) }
            val projects =
                db.projectQueries
                    .selectAll()
                    .executeAsList()
                    .associate { it.id to it.name }
            val rows = TimeLogExport.rows(entries, ExportNames(items, projects), from, to, planner.dayClock.now())
            val bytes = TimeLogCsv.encode(rows, planner.dayClock.zone(settings))
            ExportFile("planner-time-log_${from}_to_$to.csv", bytes, rows.size)
        }
    }
}
