package com.kyle.planner.importing

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

private fun parse(text: String) = ImportParser.parse(text.encodeToByteArray())

private fun valid(text: String): ImportFile = assertIs<ImportParseResult.Valid>(parse(text)).file

private fun errors(text: String): List<String> = assertIs<ImportParseResult.Invalid>(parse(text)).errors.map { "${it.path}: ${it.message}" }

private fun file(projects: String) = """{"format":"planner-import","version":1,"projects":[$projects]}"""

private fun project(tasks: String) = """{"externalId":"p","name":"P","tasks":[$tasks]}"""

class ImportParserTest {
    @Test
    fun theWhitePaperExampleIsRead() {
        val read =
            valid(
                """
                {"format":"planner-import","version":1,"projects":[{"externalId":"asana:1","name":" Cardiology elective prep ","notes":"",
                  "tasks":[{"externalId":"asana:2","title":"Read heart failure guideline","notes":"","dueDate":"2027-01-15",
                    "done":false,"priority":"high","subtasks":[{"externalId":"asana:3","title":"Section 1","done":true,"subtasks":[]}]}]}]}
                """,
            )
        val project = read.projects.single()
        assertEquals("Cardiology elective prep", project.name)
        val task = project.tasks.single()
        assertEquals(Stated<LocalDate?>(LocalDate(2027, 1, 15)), task.dueDate)
        assertEquals("" to 3, task.notes to task.priority)
        assertEquals(false, task.done)
        val sub = task.subtasks.single()
        assertEquals(true, sub.done)
        assertNull(sub.notes, "not mentioned")
        assertNull(sub.dueDate, "not mentioned")
    }

    @Test
    fun optionalFieldsMayBeAbsentOrNull() {
        val nulls = """{"externalId":"u","title":"U","notes":null,"dueDate":null,"priority":null}"""
        val tasks =
            valid(file(project("""{"externalId":"t","title":"T"},$nulls""")))
                .projects
                .single()
                .tasks
        assertEquals(listOf(false, false), tasks.map { it.done })
        assertNull(tasks[0].dueDate)
        assertEquals(Stated<LocalDate?>(null), tasks[1].dueDate)
        assertEquals("", tasks[1].notes)
        assertEquals(emptyList(), valid(file("""{"externalId":"p","name":"P"}""")).projects.single().tasks)
    }

    @Test
    fun formatAndVersionMustMatch() {
        assertEquals(
            listOf("$.format: must be \"planner-import\"", "$.version: must be 1", "$.projects: is missing"),
            errors("""{"format":"other","version":2}"""),
        )
        assertEquals(listOf("$.version: must be 1"), errors("""{"format":"planner-import","version":"1","projects":[]}"""))
        assertEquals(listOf("$.projects: must be a list [ … ]"), errors("""{"format":"planner-import","version":1,"projects":{}}"""))
        assertEquals(listOf("$: must be an object { … }"), errors("[]"))
    }

    @Test
    fun everyErrorNamesItsJsonPath() {
        val bad =
            """{"externalId":"t1","title":" ","dueDate":"15.01.2027","done":"yes","priority":"urgent"},
               {"title":"no id","notes":5,"subtasks":[{"externalId":"s","title":"ok","due_date":"2027-01-01"}, 3]}"""
        val at = "$.projects[0].tasks"
        assertEquals(
            listOf(
                "$at[0].title: must be a non-empty text",
                "$at[0].dueDate: must be a date as YYYY-MM-DD",
                "$at[0].priority: must be \"low\", \"medium\" or \"high\"",
                "$at[0].done: must be true or false",
                "$at[1].externalId: is missing",
                "$at[1].notes: must be a text",
                "$at[1].subtasks[0].due_date: is not a field of this format",
                "$at[1].subtasks[1]: must be an object { … }",
            ),
            errors(file(project(bad))),
        )
        assertEquals(listOf("$.projects[0].name: is missing"), errors(file("""{"externalId":"p"}""")))
    }

    @Test
    fun externalIdsMustBeUniquePerTypeAcrossTheWholeFile() {
        val nested = """{"externalId":"a","title":"A","subtasks":[{"externalId":"a","title":"again"}]}"""
        assertEquals(
            listOf(
                "$.projects[0].tasks[0].subtasks[0].externalId: is the same as in $.projects[0].tasks[0]",
                "$.projects[1].externalId: is the same as in $.projects[0]",
                "$.projects[1].tasks[0].externalId: is the same as in $.projects[0].tasks[0]",
            ),
            errors(file(project(nested) + "," + project("""{"externalId":"a","title":"A"}"""))),
        )
        // a project and a task may share a key: uniqueness is per type
        valid(file(project("""{"externalId":"p","title":"same key as the project"}""")))
    }

    @Test
    fun onlyTheFirstErrorsAreListedButAllAreCounted() {
        val result = assertIs<ImportParseResult.Invalid>(parse(file(List(30) { "{}" }.joinToString(","))))
        assertEquals(ImportParser.SHOWN_ERRORS, result.errors.size)
        assertEquals(60, result.total)
    }

    @Test
    fun brokenHugeAndHostileFilesAreRefused() {
        fun only(result: ImportParseResult) = assertIs<ImportParseResult.Invalid>(result).errors.single().message

        assertEquals(true, only(parse("{\"format\":")).startsWith("Not a JSON file"))
        assertEquals(true, only(parse("")).startsWith("Not a JSON file"))
        assertEquals("The file is larger than 5 MB", only(ImportParser.parse(ByteArray(ImportParser.MAX_BYTES + 1))))
        assertEquals("The file is not UTF-8 text", only(ImportParser.parse(byteArrayOf(0x7B, -1, -2, 0x7D))))
        assertEquals("The file is nested too deeply", only(parse("[".repeat(100_000))))
        val rows = List(ImportParser.MAX_ROWS) { """{"externalId":"t$it","title":"T"}""" }.joinToString(",")
        assertEquals("more than 10000 projects and tasks", only(parse(file(project(rows)))))
    }

    @Test
    fun aByteOrderMarkAndBracketsInsideTextsAreFine() {
        val notes = "[".repeat(500) + "\\\"" + "{".repeat(500)
        valid("\uFEFF" + file(project("""{"externalId":"t","title":"T","notes":"$notes"}""")))
    }

    @Test
    fun aKeyRepeatedInOneObjectIsRefused() {
        fun only(text: String) = errors(text).single()

        val twice = """{"format":"planner-import","version":1,"projects":[${project("")}],"projects":[]}"""
        assertEquals("$.projects: appears twice in the same object", only(twice))
        assertEquals(
            "$.projects[0].tasks[1].title: appears twice in the same object",
            only(file(project("""{"externalId":"a","title":"A"},{"externalId":"b","title":"B", "title" :"C"}"""))),
        )
        // an escaped spelling is the same key
        assertEquals(
            "$.projects[0].name: appears twice in the same object",
            only(file("""{"externalId":"p","name":"P","na\u006de":"Q"}""")),
        )
        // the same words as values, in other objects or inside texts are fine
        val task = """{"externalId":"t","title":"title","notes":"\"title\": {\\"}"""
        valid(file(project(task) + "," + """{"externalId":"q","name":"name"}"""))
    }
}
