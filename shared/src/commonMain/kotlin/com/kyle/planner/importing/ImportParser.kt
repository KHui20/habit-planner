package com.kyle.planner.importing

import com.kyle.planner.domain.Item
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull

private const val FORMAT = "planner-import"
private const val VERSION = 1L
private const val MEDIUM = 2
private const val MAX_MEGABYTES = 5
private val PRIORITIES = mapOf("low" to 1, "medium" to MEDIUM, "high" to Item.PRIORITY_HIGHEST)

private val ROOT_KEYS = setOf("format", "version", "projects")
private val PROJECT_KEYS = setOf("externalId", "name", "notes", "tasks")
private val TASK_KEYS = setOf("externalId", "title", "notes", "dueDate", "done", "priority", "subtasks")

/** Reads and validates a whole import file; it never writes anything. */
object ImportParser {
    const val MAX_BYTES = MAX_MEGABYTES * 1024 * 1024

    /** Projects and tasks together. */
    const val MAX_ROWS = 10_000

    /** Brackets inside brackets; a subtask level takes two, so this allows about 90 levels of subtasks. */
    const val MAX_NESTING = 200
    const val SHOWN_ERRORS = 10

    fun parse(bytes: ByteArray): ImportParseResult {
        if (bytes.size > MAX_BYTES) return invalid("The file is larger than $MAX_MEGABYTES MB")
        val text = decode(bytes) ?: return invalid("The file is not UTF-8 text")
        // checked before parsing: a very deeply nested file would overflow the stack of the JSON parser
        return if (nesting(text) > MAX_NESTING) invalid("The file is nested too deeply") else read(text)
    }

    private fun decode(bytes: ByteArray): String? =
        try {
            bytes.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF")
        } catch (_: CharacterCodingException) {
            null
        }

    private fun read(text: String): ImportParseResult {
        val root =
            try {
                Json.parseToJsonElement(text)
            } catch (e: IllegalArgumentException) {
                // SerializationException; its message can quote the whole file, so only the first line is kept
                val reason = e.message.orEmpty().substringBefore('\n')
                return invalid("Not a JSON file: " + reason.take(MAX_REASON))
            }
        val repeated = repeatedKey(text) ?: return Reader().read(root)
        return ImportParseResult.Invalid(listOf(ImportError(repeated, "appears twice in the same object")))
    }

    private const val MAX_REASON = 160

    private fun invalid(message: String) = ImportParseResult.Invalid(listOf(ImportError("$", message)))

    /** The deepest bracket nesting of [text], brackets inside strings not counted. */
    private fun nesting(text: String): Int {
        var depth = 0
        var deepest = 0
        var inString = false
        var escaped = false
        for (c in text) {
            when {
                escaped -> escaped = false
                inString -> if (c == '\\') escaped = true else inString = c != '"'
                c == '"' -> inString = true
                c == '{' || c == '[' -> deepest = maxOf(deepest, ++depth)
                c == '}' || c == ']' -> depth--
            }
        }
        return deepest
    }
}

/** Walks the parsed tree; the file is only returned if there is no error. */
private class Reader : FieldReader() {
    private var rows = 0

    /** externalId -> path of the first row that used it, per type. */
    private val projectIds = mutableMapOf<String, String>()
    private val taskIds = mutableMapOf<String, String>()

    fun read(root: JsonElement): ImportParseResult {
        val projects = root(root)
        if (rows > ImportParser.MAX_ROWS) fail("$", "more than ${ImportParser.MAX_ROWS} projects and tasks")
        return if (errorCount == 0) {
            ImportParseResult.Valid(ImportFile(projects))
        } else {
            ImportParseResult.Invalid(errors, errorCount)
        }
    }

    private fun root(element: JsonElement): List<ImportProject> {
        val root = obj(element, "$", ROOT_KEYS) ?: return emptyList()
        val format = root["format"] as? JsonPrimitive
        if (format?.isString != true || format.content != FORMAT) fail("$.format", "must be \"$FORMAT\"")
        val version = root["version"] as? JsonPrimitive
        if (version == null || version.isString || version.longOrNull != VERSION) fail("$.version", "must be $VERSION")
        if ("projects" !in root) fail("$.projects", "is missing")
        return list(root, "projects", "$") { item, path -> project(item, path) }
    }

    private fun project(
        element: JsonElement,
        path: String,
    ): ImportProject? {
        rows++
        val row = obj(element, path, PROJECT_KEYS) ?: return null
        val id = externalId(row, path, projectIds)
        val name = required(row, "name", path)
        val notes = optionalText(row, "notes", path)
        val tasks = list(row, "tasks", path) { item, at -> task(item, at) }
        return if (id != null && name != null) ImportProject(id, name, notes, tasks) else null
    }

    private fun task(
        element: JsonElement,
        path: String,
    ): ImportTask? {
        rows++
        val row = obj(element, path, TASK_KEYS) ?: return null
        val id = externalId(row, path, taskIds)
        val title = required(row, "title", path)
        val notes = optionalText(row, "notes", path)
        val due = dueDate(row, path)
        val priority = priority(row, path)
        val done = done(row, path)
        val subtasks = list(row, "subtasks", path) { item, at -> task(item, at) }
        return if (id != null && title != null) ImportTask(id, title, notes, due, priority, done, subtasks) else null
    }

    private fun externalId(
        row: JsonObject,
        path: String,
        seen: MutableMap<String, String>,
    ): String? {
        val id = required(row, "externalId", path, trim = false) ?: return null
        val first = seen.getOrPut(id) { path }
        if (first != path) fail("$path.externalId", "is the same as in $first")
        return id
    }
}

/** Reads single fields, noting every problem with its JSON path. */
private abstract class FieldReader {
    protected val errors = mutableListOf<ImportError>()
    protected var errorCount = 0
        private set

    protected fun fail(
        path: String,
        message: String,
    ) {
        errorCount++
        if (errors.size < ImportParser.SHOWN_ERRORS) errors += ImportError(path, message)
    }

    protected fun obj(
        element: JsonElement,
        path: String,
        keys: Set<String>,
    ): JsonObject? {
        val row = element as? JsonObject
        if (row == null) {
            fail(path, "must be an object { … }")
        } else {
            row.keys.filter { it !in keys }.forEach { fail("$path.$it", "is not a field of this format") }
        }
        return row
    }

    /** The optional array [name]; absent reads as empty. */
    protected fun <T : Any> list(
        row: JsonObject,
        name: String,
        path: String,
        read: (JsonElement, String) -> T?,
    ): List<T> {
        val value = row[name] ?: return emptyList()
        if (value !is JsonArray) {
            fail("$path.$name", "must be a list [ … ]")
            return emptyList()
        }
        return value.mapIndexedNotNull { index, item -> read(item, "$path.$name[$index]") }
    }

    /** A string that must be there and must not be blank. */
    protected fun required(
        row: JsonObject,
        name: String,
        path: String,
        trim: Boolean = true,
    ): String? {
        val value = row[name] as? JsonPrimitive
        val text = value?.takeIf { it.isString }?.content
        if (text.isNullOrBlank()) {
            fail("$path.$name", if (name in row) "must be a non-empty text" else "is missing")
            return null
        }
        return if (trim) text.trim() else text
    }

    /** Null if absent; "" if the file says null. */
    protected fun optionalText(
        row: JsonObject,
        name: String,
        path: String,
    ): String? {
        val value = row[name] ?: return null
        if (value is JsonNull) return ""
        val text = (value as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (text == null) fail("$path.$name", "must be a text")
        return text
    }

    protected fun dueDate(
        row: JsonObject,
        path: String,
    ): Stated<LocalDate?>? {
        val value = row["dueDate"] ?: return null
        if (value is JsonNull) return Stated(null)
        val text = (value as? JsonPrimitive)?.takeIf { it.isString }?.content
        val date = text?.let { LocalDate.Formats.ISO.parseOrNull(it) }
        if (date == null) fail("$path.dueDate", "must be a date as YYYY-MM-DD")
        return date?.let { Stated(it) }
    }

    protected fun priority(
        row: JsonObject,
        path: String,
    ): Int {
        val value = row["priority"]
        if (value == null || value is JsonNull) return Item.PRIORITY_NONE
        val level = (value as? JsonPrimitive)?.takeIf { it.isString }?.let { PRIORITIES[it.content] }
        if (level == null) fail("$path.priority", "must be \"low\", \"medium\" or \"high\"")
        return level ?: Item.PRIORITY_NONE
    }

    protected fun done(
        row: JsonObject,
        path: String,
    ): Boolean {
        val value = row["done"] ?: return false
        val done = (value as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
        if (done == null) fail("$path.done", "must be true or false")
        return done ?: false
    }
}
