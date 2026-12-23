package com.kyle.planner.data

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** Describes a synced entity: its name in the change log, its table and its columns. */
abstract class EntitySpec(
    val entity: String,
    val table: String,
) {
    private val registered = mutableListOf<Column>()

    val columns: List<Column> get() = registered

    fun column(field: String): Column? = registered.firstOrNull { it.field == field }

    open fun acceptsId(entityId: String): Boolean = entityId.isNotEmpty()

    /** Columns besides `id` that a new row needs (derived from the entity id). */
    open fun identityColumns(entityId: String): List<Pair<String, String>> = emptyList()

    protected fun text(
        field: String,
        nullable: Boolean = false,
        accepts: (String) -> Boolean = { true },
    ): Column = add(field, ColumnType.TEXT, nullable, accepts)

    protected fun integer(
        field: String,
        nullable: Boolean = false,
    ): Column = add(field, ColumnType.INTEGER, nullable) { true }

    protected fun boolean(
        field: String,
        nullable: Boolean = false,
    ): Column = add(field, ColumnType.BOOLEAN, nullable) { true }

    protected fun json(
        field: String,
        accepts: (String) -> Boolean,
    ): Column = add(field, ColumnType.JSON, false, accepts)

    private fun add(
        field: String,
        type: ColumnType,
        nullable: Boolean,
        accepts: (String) -> Boolean,
    ): Column = Column(field, snakeCase(field), type, nullable, accepts).also { registered += it }

    private fun snakeCase(field: String): String = UPPER.replace(field) { "_" + it.value.lowercase() }

    protected companion object {
        private val UPPER = Regex("[A-Z]")

        val isoDate: (String) -> Boolean = { LocalDate.Formats.ISO.parseOrNull(it) != null }
        val isoTime: (String) -> Boolean = { LocalTime.Formats.ISO.parseOrNull(it) != null }

        inline fun <reified E : Enum<E>> enumName(): (String) -> Boolean = { text -> enumValues<E>().any { it.name == text } }
    }
}
