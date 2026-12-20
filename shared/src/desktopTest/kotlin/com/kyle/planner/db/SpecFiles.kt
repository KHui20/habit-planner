package com.kyle.planner.db

import java.io.File

/** Reads the SQL extracted from the 0.1.0 APK (docs/spec) and normalises whitespace for comparison. */
object SpecFiles {
    private val dir = File(requireNotNull(System.getProperty("planner.specDir")) { "planner.specDir not set" })

    fun normalise(sql: String): String =
        sql
            .trim()
            .removeSuffix(";")
            .replace(Regex("\\s+"), " ")
            .trim()

    /** Normalised statements of the schema file (see [rawSchemaStatements]). */
    fun schemaStatements(): List<String> = rawSchemaStatements().map(::normalise)

    /** Statements of the schema file as written: header comment lines (column 0) dropped, split on blank lines. */
    fun rawSchemaStatements(): List<String> =
        File(dir, "schema-v2-from-apk.sql")
            .readLines()
            .filterNot { it.startsWith("--") }
            .joinToString("\n")
            .split(Regex("\\n\\s*\\n"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    /** Statements of the queries file: header comments dropped, split on a trailing ';'. */
    fun queryStatements(): List<String> =
        File(dir, "queries-from-apk.sql")
            .readLines()
            .filterNot { it.startsWith("--") }
            .joinToString("\n")
            .split(Regex(";\\s*\\n|;\\s*$"))
            .map(::normalise)
            .filter { it.isNotEmpty() }
}
