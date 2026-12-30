@file:Suppress(
    "CyclomaticComplexMethod",
    "LongMethod",
    "ReturnCount",
    "TooGenericExceptionCaught",
    "SwallowedException",
    "LoopWithTooManyJumpStatements",
    "NestedBlockDepth",
    "LargeClass",
    "TooManyFunctions",
    "MaxLineLength",
    "FunctionNaming",
)

package com.kyle.planner.data

import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.importing.ImportFile
import com.kyle.planner.importing.ImportProject
import com.kyle.planner.importing.ImportTask
import com.kyle.planner.importing.Stated
import com.kyle.planner.planning.Backlog
import com.kyle.planner.planning.DayPlanner
import com.kyle.planner.planning.ExportItem
import com.kyle.planner.planning.ExportNames
import com.kyle.planner.planning.PlanViews
import com.kyle.planner.planning.PlanningStore
import com.kyle.planner.planning.TimeLogExport
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.QuickAddDraft
import com.kyle.planner.ui.model.RepeatDraft
import com.kyle.planner.ui.model.RepeatKind
import com.kyle.planner.ui.setDone
import kotlinx.coroutines.flow.first
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlin.random.Random
import kotlin.time.Instant

/**
 * Tester's own oracle for T-025: what the user sees (tables with every column, and the derived views the screens are
 * built from), and a random driver over every user write. Independent of the developer's `Undoable`.
 */
internal class TesterHistoryWorld(
    seed: Int,
) {
    val t = TestPlanner("d")
    val env = AppEnv(t.planner)
    val planner = env.planner
    val planning = env.planning
    val writer = planner.writer
    val random = Random(seed)
    val log = mutableListOf<String>()

    /** The autosave group of the last write, when it was a text field's autosave; null otherwise. */
    var group: Any? = null
    private val visits = listOf(Any(), Any())
    private val store = PlanningStore(planner)

    private val thursday = LocalDate(2026, 12, 24)
    private val viewNow = Instant.fromEpochMilliseconds(TestPlanner.START_MS + 3_600_000L * 5)

    private fun columns(table: String): List<String> {
        val names = mutableListOf<String>()
        t.driver.executeQuery(null, "PRAGMA table_info($table)", { cursor ->
            while (cursor.next().value) names += cursor.getString(1)!!
            app.cash.sqldelight.db.QueryResult
                .Value(Unit)
        }, 0)
        return names
    }

    private val columnCache = mutableMapOf<String, List<String>>()

    private fun table(name: String): List<Map<String, String?>> {
        val columns = columnCache.getOrPut(name) { columns(name) }
        return t.rows(name).map { row -> columns.indices.associate { columns[it] to row[it] } }
    }

    /** Every user-visible row and field, and every derived view. Sync bookkeeping is left out. */
    fun snapshot(views: Boolean = true): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val clocks = t.rows("field_clock") // entity, entity_id, field, hlc, change_id, value_json
        val undone = clocks.filter { it[2] == "undone" && it[5] == "true" }.map { it[0]!! to it[1]!! }.toSet()
        for (name in listOf("project", "item", "schedule", "occurrence", "time_entry")) {
            table(name)
                .filterNot { row ->
                    val dead = row["deleted"] == "1"
                    if (name == "project" || name == "item") dead && (name to row["id"]) in undone else dead
                }.forEach { out["$name/${it["id"]}"] = it.toString() }
        }
        val settings = table("settings")
        out["settings"] =
            settings.singleOrNull()?.toString()
                ?: "{id=global, day_start=00:00, cascade_default=1, time_zone=null}"
        val cascade = clocks.filter { it[0] == "day" && it[2] == "cascadeTimes" }.associate { it[1] to it[3]!! }
        val unset =
            clocks
                .filter { it[0] == "day" && it[2] == "undone" && it[5] == "true" && (cascade[it[1]] ?: "") < it[3]!! }
                .map { it[1] }
                .toSet()
        table("day_setting").filter { it["id"] !in unset }.forEach { out["day/${it["id"]}"] = it.toString() }
        out["trash/dates"] = trashDates().toSortedMap().toString()
        if (views) addViews(out)
        return out
    }

    /**
     * T-030, D66: what dates each project and item in the trash, as "entity/id" to the clock of the user's delete.
     * Worked out here from the raw clocks, apart from production's reading of them. Part of the snapshot, so that Undo
     * and Redo must put every date back exactly.
     */
    fun trashDates(): Map<String, String> {
        val clocks = t.rows("field_clock") // entity, entity_id, field, hlc, change_id, value_json

        fun of(field: String) = clocks.filter { it[2] == field }.associate { "${it[0]}/${it[1]}" to it }
        val deleted = of("deleted")
        val again = of("deletedSince")
        val notThere = (of("undone").filterValues { it[5] == "true" }.keys) + of("erased").keys
        return listOf("project", "item")
            .flatMap { name -> table(name).filter { it["deleted"] == "1" }.map { "$name/${it["id"]}" } }
            .filterNot { it in notThere }
            .associateWith { key ->
                val clock = deleted.getValue(key)[3]!!
                again[key]?.takeIf { it[3]!! > clock }?.let { it[5]!!.trim('"') } ?: clock
            }
    }

    private fun addViews(out: MutableMap<String, String>) {
        val data = store.loadAll()
        for (offset in -5..16) {
            val date = thursday.plus(offset, DateTimeUnit.DAY)
            out["view/day/$date"] = DayPlanner.plan(data, date, thursday, viewNow).toString()
        }
        out["view/backlog"] = Backlog.groups(data, thursday).toString()
        out["view/tree"] = PlanViews.tree(data, thursday).toString()
        out["view/trash"] =
            kotlinx.coroutines.runBlocking {
                planner.trash
                    .index()
                    .groups()
                    .sortedBy { it.root.id }
                    .joinToString("\n") { "${it.root} ${it.members} ${it.blockedBy} ${it.deletedClock}" }
            }
        val deleted = store.loadDeleted(thursday.plus(-5, DateTimeUnit.DAY), thursday.plus(16, DateTimeUnit.DAY))
        out["view/deletedRows"] =
            deleted.data.items
                .map { it.toString() }
                .sorted()
                .toString() +
            deleted.data.occurrences
                .map { it.toString() }
                .sorted()
        val items =
            planner.db.itemQueries
                .selectAll()
                .executeAsList()
                .associate { it.id to ExportItem(it.title, it.kind, it.project_id, it.parent_id) }
        val projects =
            planner.db.projectQueries
                .selectAll()
                .executeAsList()
                .associate { it.id to it.name }
        out["view/export"] =
            TimeLogExport
                .rows(
                    data.timeEntries,
                    ExportNames(items, projects),
                    thursday.plus(-30, DateTimeUnit.DAY),
                    thursday.plus(30, DateTimeUnit.DAY),
                    viewNow,
                ).joinToString("\n")
    }

    private fun date() = thursday.plus(random.nextInt(-3, 8), DateTimeUnit.DAY)

    private fun time(): String = if (random.nextInt(3) == 0) "" else "%02d:%02d".format(random.nextInt(0, 23), random.nextInt(4) * 15)

    private fun minutes(): String = if (random.nextInt(3) == 0) "" else listOf("15", "30", "45", "90")[random.nextInt(4)]

    private fun word() = "w" + random.nextInt(1000)

    private suspend fun items(): List<Item> = planner.items.observeAll().first()

    private suspend fun item(): Item? = items().let { if (it.isEmpty()) null else it.random(random) }

    private suspend fun projects() = planner.projects.observeAll().first()

    private suspend fun line(): Pair<String, LocalDate>? {
        repeat(8) {
            val day = date()
            val lines = planning.days.day(day).lines
            if (lines.isNotEmpty()) return lines.random(random).item.id to day
        }
        return null
    }

    private fun repeatDraft(): RepeatDraft =
        when (random.nextInt(5)) {
            0 -> RepeatDraft(RepeatKind.DAILY)
            1 -> RepeatDraft(RepeatKind.WEEKDAYS, setOf(DayOfWeek.entries.random(random), DayOfWeek.THURSDAY))
            2 -> RepeatDraft(RepeatKind.EVERY_N_DAYS, n = random.nextInt(1, 4).toString())
            3 -> RepeatDraft(RepeatKind.TIMES_PER_WEEK, n = random.nextInt(1, 4).toString())
            else -> RepeatDraft()
        }

    private fun importTask(depth: Int): ImportTask =
        ImportTask(
            "x" + random.nextInt(12),
            word(),
            notes = if (random.nextBoolean()) word() else null,
            dueDate = if (random.nextInt(3) == 0) Stated(date()) else null,
            done = random.nextInt(3) == 0,
            subtasks = if (depth < 2 && random.nextInt(3) == 0) listOf(importTask(depth + 1)) else emptyList(),
        )

    private fun importFile(): ImportFile {
        val used = mutableSetOf<String>()

        fun unique(task: ImportTask): ImportTask? =
            if (!used.add(task.externalId)) {
                null
            } else {
                task.copy(subtasks = task.subtasks.mapNotNull(::unique))
            }
        val ids = listOf("P1", "P2", "P3").shuffled(random).take(random.nextInt(1, 3))
        return ImportFile(
            ids.map { id ->
                ImportProject(
                    id,
                    id + word(),
                    notes = if (random.nextBoolean()) word() else null,
                    tasks = List(random.nextInt(0, 5)) { importTask(0) }.mapNotNull(::unique),
                )
            },
        )
    }

    /** One random user change through the same entry points the screens use. Returns its name. */
    suspend fun randomWrite(): String {
        t.clock.nowMs += 1_000
        group = null
        val op = random.nextInt(OPS)
        val name = run(op)
        log += name
        return name
    }

    private suspend fun run(op: Int): String {
        when (op) {
            0, 1 -> {
                val day = date()
                val project = projects().randomOrNull(random)?.id?.takeIf { random.nextBoolean() }
                Commands.quickAdd(
                    env,
                    QuickAddDraft(
                        title = word(),
                        start = time(),
                        minutes = minutes(),
                        projectId = project,
                        priority = random.nextInt(4),
                        placeOnDay = random.nextInt(4) != 0,
                    ),
                    day,
                )
                return "quickAdd task $day"
            }
            2 -> {
                Commands.quickAdd(
                    env,
                    QuickAddDraft(title = word(), kind = ItemKind.HABIT, start = time(), minutes = minutes(), repeat = repeatDraft()),
                    date(),
                )
                return "quickAdd habit"
            }
            3 ->
                item()?.let {
                    Commands.addSubtask(env, it, word())
                    return "addSubtask ${it.id}"
                }
            4 -> {
                Commands.createProject(env, word())
                return "createProject"
            }
            5 ->
                projects().randomOrNull(random)?.let {
                    Commands.editProject(env, it.id, word(), random.nextInt(3).toLong(), if (random.nextBoolean()) word() else null)
                    return "editProject ${it.id}"
                }
            6 ->
                projects().randomOrNull(random)?.let {
                    val to = random.nextInt(4)
                    Commands.moveProject(env, it.id, to)
                    return "moveProject ${it.id} $to"
                }
            7 ->
                item()?.let { item ->
                    val kind = random.nextInt(7)
                    planner.items.update(item.id) {
                        when (kind) {
                            0 -> it.copy(title = word())
                            1 -> it.copy(notes = word())
                            2 -> it.copy(priority = random.nextInt(4))
                            3 -> it.copy(dueDate = if (random.nextBoolean()) date() else null)
                            4 -> it.copy(defaultStartTime = LocalTime(random.nextInt(23), 0), defaultMinutes = 30)
                            5 -> it.copy(targetMinutes = if (random.nextBoolean()) 20 else null)
                            else -> it.copy(reminderMinutesBefore = if (random.nextBoolean()) 10 else null)
                        }
                    }
                    return "update ${item.id} $kind"
                }
            8 ->
                item()?.let {
                    val from = date()
                    Commands.setRepeat(env, it.id, repeatDraft(), from)
                    return "setRepeat ${it.id} $from"
                }
            9, 10, 11 ->
                line()?.let { (id, day) ->
                    val status = listOf(OccurrenceStatus.DONE, OccurrenceStatus.OPEN, OccurrenceStatus.SKIPPED).random(random)
                    planning.days.setStatus(id, day, status)
                    return "setStatus $id $day $status"
                }
            12 ->
                item()?.let {
                    val day = date()
                    val done = random.nextBoolean()
                    setDone(env, it, day, done)
                    return "subtask checkbox ${it.id} $day $done"
                }
            13 ->
                item()?.let {
                    val day = date()
                    val start = if (random.nextBoolean()) LocalTime(random.nextInt(23), 30) else null
                    planning.backlog.addToDay(it.id, day, start, 30)
                    return "addToDay ${it.id} $day $start"
                }
            14 ->
                line()?.let { (id, day) ->
                    planning.backlog.removeFromDay(id, day)
                    return "removeFromDay $id $day"
                }
            15, 16 ->
                line()?.let { (id, day) ->
                    val to = date()
                    val result = planning.days.moveToDate(id, day, to)
                    return "moveToDate $id $day->$to ${result::class.simpleName}"
                }
            17 -> {
                for (offset in (-3..7).shuffled(random)) {
                    val day = thursday.plus(offset, DateTimeUnit.DAY)
                    val moved =
                        planning.days
                            .day(day)
                            .lines
                            .filter { it.status == OccurrenceStatus.MOVED }
                    if (moved.isNotEmpty()) {
                        val id = moved.random(random).item.id
                        val ok = planning.days.undoMove(id, day)
                        return "undoMove $id $day $ok"
                    }
                }
            }
            18 ->
                line()?.let { (id, day) ->
                    val to = date()
                    val start = if (random.nextBoolean()) LocalTime(random.nextInt(23), 15) else null
                    val result = planning.calendar.drop(id, day, to, start, if (random.nextBoolean()) 45 else null)
                    return "calendar drop $id $day->$to $start ${result::class.simpleName}"
                }
            19 ->
                line()?.let { (id, day) ->
                    val start = LocalTime(random.nextInt(23), random.nextInt(4) * 15)
                    planning.timeline.setTimeFrame(id, day, if (random.nextInt(4) == 0) null else start, 30)
                    return "setTimeFrame $id $day $start"
                }
            20 ->
                line()?.let { (id, day) ->
                    planning.timeline.resize(id, day, random.nextInt(1, 12) * 15)
                    return "resize $id $day"
                }
            21 ->
                line()?.let { (id, day) ->
                    val index = random.nextInt(5)
                    planning.timeline.moveTo(id, day, index)
                    return "reorder $id $day $index"
                }
            22 -> {
                val day = date()
                val on = random.nextBoolean()
                planning.timeline.setCascade(day, on)
                return "setCascade $day $on"
            }
            23 ->
                line()?.let { (id, day) ->
                    val source =
                        planning.days
                            .day(day)
                            .lines
                            .first { it.item.id == id }
                    val to = date()
                    Commands.copyTo(env, source, to)
                    return "copyTo $id $day->$to"
                }
            24 -> {
                val from = date()
                val to = date()
                planning.copy.copyDay(from, to)
                return "copyDay $from->$to"
            }
            25 -> {
                val from = date()
                val to = from.plus(7, DateTimeUnit.DAY)
                planning.copy.copyWeek(from, to)
                return "copyWeek $from->$to"
            }
            26 ->
                line()?.let { (id, day) ->
                    planning.days.startTimer(id, day)
                    return "startTimer $id $day"
                }
            27 ->
                planner.timeEntries
                    .observeAll()
                    .first()
                    .filter { it.running }
                    .randomOrNull(random)
                    ?.let {
                        planning.days.stopTimer(it.id)
                        return "stopTimer ${it.id}"
                    }
            28 ->
                line()?.let { (id, day) ->
                    Commands.logTime(env, id, day, random.nextInt(1, 90))
                    return "logTime $id $day"
                }
            29 ->
                item()?.let {
                    planner.items.delete(it.id)
                    return "delete item ${it.id}"
                }
            30 ->
                projects().randomOrNull(random)?.let {
                    planner.projects.delete(it.id)
                    return "delete project ${it.id}"
                }
            31, 32 ->
                planner.trash
                    .index()
                    .groups()
                    .randomOrNull(random)
                    ?.let {
                        val r = planner.trash.restore(it.root)
                        return "restore ${it.root} ${r::class.simpleName}"
                    }
            33 -> {
                val kind = random.nextInt(3)
                planner.settings.update {
                    when (kind) {
                        0 -> it.copy(dayStart = LocalTime(random.nextInt(4), 0))
                        1 -> it.copy(cascadeDefault = !it.cascadeDefault)
                        else -> it.copy(timeZoneId = listOf(null, "UTC", "Europe/London").random(random))
                    }
                }
                return "settings $kind"
            }
            34, 35 -> {
                val file = importFile()
                planning.importer.apply(file)
                return "import $file"
            }
            36, 37 -> {
                // the autosaves of one visit to a text field (ItemDetailScreen.AutoSaveField)
                val visit = random.nextInt(visits.size)
                val id =
                    planner.db.itemQueries
                        .selectLive()
                        .executeAsList()
                        .getOrNull(visit)
                        ?.id ?: return "autosave: no item"
                val text = "t" + random.nextInt(3)
                val title = random.nextBoolean()
                group = visits[visit] to id
                writer.asOneStep(group!!) {
                    planner.items.update(id) { if (title) it.copy(title = text) else it.copy(notes = text) }
                }
                return "autosave $id $text title=$title visit=$visit"
            }
        }
        return "none($op)"
    }

    /** Some data to start from, so that most operations find something; then the history starts empty. */
    suspend fun seedData() {
        repeat(40) {
            t.clock.nowMs += 1_000
            try {
                run(listOf(0, 1, 2, 3, 4, 0, 2, 9, 13, 26, 28, 34, 24, 8, 29)[random.nextInt(15)])
            } catch (refused: IllegalStateException) {
                log += "seed refused: ${refused.message}"
            } catch (refused: IllegalArgumentException) {
                log += "seed refused: ${refused.message}"
            }
        }
        writer.history.clear()
        log.clear()
    }

    companion object {
        const val OPS = 38
    }
}

/** A readable list of what differs between two snapshots. */
internal fun differences(
    expected: Map<String, String>,
    actual: Map<String, String>,
): String =
    (expected.keys + actual.keys)
        .filter { expected[it] != actual[it] }
        .take(8)
        .joinToString("\n") { "  $it\n    expected ${expected[it]}\n    actual   ${actual[it]}" }
