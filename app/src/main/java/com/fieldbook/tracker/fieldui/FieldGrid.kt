package com.fieldbook.tracker.fieldui

/**
 * Builds the grid shown by the field map: one cell per (row, column) position, colored by how
 * many of the active traits each entry already has.
 *
 * Plain Kotlin, no Android dependencies, so it is unit tested on the JVM.
 */
object FieldGrid {

    /** Maximum distinct values on one axis; beyond this the chosen attribute is not a grid axis. */
    const val MAX_AXIS_VALUES = 300

    private val ROW_NAMES = listOf("row", "rows", "linha", "linhas", "fila", "range", "ranges", "y")
    private val COLUMN_NAMES = listOf("column", "columns", "col", "cols", "coluna", "colunas", "x")

    enum class Status { NONE, PARTIAL, COMPLETE }

    /** An observation unit and its attribute values (row, column, plot...). */
    data class Entry(val uniqueId: String, val attributes: Map<String, String?>)

    /** One grid position. Usually holds one entry; more when the axes do not identify entries. */
    data class Cell(
        val row: Int,
        val column: Int,
        val label: String,
        val uniqueIds: List<String>,
        val status: Status
    )

    data class Totals(val complete: Int, val partial: Int, val none: Int)

    sealed class Result {
        data class Ok(
            val rowValues: List<String>,
            val columnValues: List<String>,
            val cells: List<Cell>,
            val totals: Totals,
            /** Entries without a value for one of the axes, left out of the grid. */
            val unplaced: Int
        ) : Result()

        data class TooManyValues(val attribute: String, val count: Int) : Result()

        object Empty : Result()
    }

    /**
     * Picks default row and column attributes: well known names first (row/linha, column/coluna),
     * then the field's primary and secondary names.
     */
    fun guessAxes(
        attributeNames: List<String>,
        primaryName: String?,
        secondaryName: String?
    ): Pair<String?, String?> {

        fun find(candidates: List<String>) =
            candidates.firstNotNullOfOrNull { c -> attributeNames.firstOrNull { it.equals(c, ignoreCase = true) } }

        val row = find(ROW_NAMES) ?: primaryName?.takeIf { it in attributeNames } ?: attributeNames.firstOrNull()
        val column = find(COLUMN_NAMES)
            ?: secondaryName?.takeIf { it in attributeNames && it != row }
            ?: attributeNames.firstOrNull { it != row }
        return row to column
    }

    /** Sorts numbers numerically and puts them before text, which sorts alphabetically. */
    fun sortValues(values: Collection<String>): List<String> =
        values.distinct().sortedWith(compareBy<String>(
            { it.trim().toDoubleOrNull() == null },
            { it.trim().toDoubleOrNull() ?: 0.0 },
            { it.lowercase() }
        ))

    fun status(observedTraits: Int, traitCount: Int): Status = when {
        observedTraits <= 0 -> Status.NONE
        traitCount in 1..observedTraits -> Status.COMPLETE
        else -> Status.PARTIAL
    }

    /**
     * @param observedTraitsByUnit number of active traits with data, per unique id
     * @param traitCount number of active traits
     * @param labelAttribute attribute written inside each cell (plot number...); null uses the unique id
     */
    fun build(
        entries: List<Entry>,
        rowAttribute: String,
        columnAttribute: String,
        labelAttribute: String?,
        observedTraitsByUnit: Map<String, Int>,
        traitCount: Int
    ): Result {

        fun value(entry: Entry, attribute: String) = entry.attributes[attribute]?.trim()?.takeIf { it.isNotEmpty() }

        val placed = entries.filter { value(it, rowAttribute) != null && value(it, columnAttribute) != null }
        if (placed.isEmpty()) return Result.Empty

        val rowValues = sortValues(placed.mapNotNull { value(it, rowAttribute) })
        if (rowValues.size > MAX_AXIS_VALUES) return Result.TooManyValues(rowAttribute, rowValues.size)

        val columnValues = sortValues(placed.mapNotNull { value(it, columnAttribute) })
        if (columnValues.size > MAX_AXIS_VALUES) return Result.TooManyValues(columnAttribute, columnValues.size)

        val rowIndex = rowValues.withIndex().associate { it.value to it.index }
        val columnIndex = columnValues.withIndex().associate { it.value to it.index }

        val unitStatus = entries.associate {
            it.uniqueId to status(observedTraitsByUnit[it.uniqueId] ?: 0, traitCount)
        }

        val cells = placed
            .groupBy { rowIndex.getValue(value(it, rowAttribute)!!) to columnIndex.getValue(value(it, columnAttribute)!!) }
            .map { (position, group) ->
                val statuses = group.map { unitStatus.getValue(it.uniqueId) }
                Cell(
                    row = position.first,
                    column = position.second,
                    label = group.first().let { e -> labelAttribute?.let { value(e, it) } ?: e.uniqueId } +
                        if (group.size > 1) " +${group.size - 1}" else "",
                    uniqueIds = group.map { it.uniqueId },
                    status = when {
                        statuses.all { it == Status.COMPLETE } -> Status.COMPLETE
                        statuses.all { it == Status.NONE } -> Status.NONE
                        else -> Status.PARTIAL
                    }
                )
            }
            .sortedWith(compareBy({ it.row }, { it.column }))

        val totals = unitStatus.values.let { s ->
            Totals(
                complete = s.count { it == Status.COMPLETE },
                partial = s.count { it == Status.PARTIAL },
                none = s.count { it == Status.NONE }
            )
        }

        return Result.Ok(rowValues, columnValues, cells, totals, entries.size - placed.size)
    }
}
