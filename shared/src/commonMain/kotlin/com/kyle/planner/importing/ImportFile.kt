package com.kyle.planner.importing

import kotlinx.datetime.LocalDate

/** A validated `planner-import` version 1 file (white paper, "Project import"). */
data class ImportFile(
    val projects: List<ImportProject>,
)

data class ImportProject(
    val externalId: String,
    val name: String,
    /** Projects have no notes in the database; kept so the preview can say that they are not stored. */
    val notes: String = "",
    val tasks: List<ImportTask> = emptyList(),
)

/** A field the file mentions: [value] null means the file states "none". */
data class Stated<T>(
    val value: T,
)

data class ImportTask(
    val externalId: String,
    val title: String,
    /** Null when the file does not mention notes: an existing task then keeps its own. */
    val notes: String? = null,
    /** Null when the file does not mention a due date: an existing task then keeps its own. */
    val dueDate: Stated<LocalDate?>? = null,
    /** Used for new tasks only; a re-import does not change priorities. */
    val priority: Int = 0,
    val done: Boolean = false,
    val subtasks: List<ImportTask> = emptyList(),
)

/** One thing wrong with a file: where ([path], a JSON path) and what. */
data class ImportError(
    val path: String,
    val message: String,
)

sealed interface ImportParseResult {
    data class Valid(
        val file: ImportFile,
    ) : ImportParseResult

    /** [errors] are the first few of [total]; nothing of such a file is imported. */
    data class Invalid(
        val errors: List<ImportError>,
        val total: Int = errors.size,
    ) : ImportParseResult
}
