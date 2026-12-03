package com.fieldbook.tracker.fieldui

import com.fieldbook.tracker.fieldui.FieldGrid.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FieldGridTest {

    private fun entry(id: String, row: String?, col: String?, plot: String = id) =
        FieldGrid.Entry(id, mapOf("row" to row, "col" to col, "plot" to plot))

    @Test
    fun guessAxesPrefersKnownNames() {
        assertEquals("Linha" to "Coluna",
            FieldGrid.guessAxes(listOf("plot_id", "Linha", "Coluna", "Rep"), "Rep", "plot_id"))
        assertEquals("row" to "column",
            FieldGrid.guessAxes(listOf("plot_id", "column", "row"), null, null))
    }

    @Test
    fun guessAxesFallsBackToPrimaryAndSecondary() {
        assertEquals("Bloco" to "Parcela",
            FieldGrid.guessAxes(listOf("ID", "Bloco", "Parcela"), "Bloco", "Parcela"))
        assertEquals("A" to "B", FieldGrid.guessAxes(listOf("A", "B"), null, null))
        assertEquals("A" to null, FieldGrid.guessAxes(listOf("A"), null, null))
    }

    @Test
    fun sortValuesIsNumericAware() {
        assertEquals(listOf("1", "2", "10", "B1", "b2"), FieldGrid.sortValues(listOf("10", "b2", "2", "B1", "1", "2")))
        assertEquals(listOf("1.5", "02", "3"), FieldGrid.sortValues(listOf("3", "02", "1.5")))
    }

    @Test
    fun status() {
        assertEquals(Status.NONE, FieldGrid.status(0, 3))
        assertEquals(Status.PARTIAL, FieldGrid.status(2, 3))
        assertEquals(Status.COMPLETE, FieldGrid.status(3, 3))
        // no active traits: nothing can be complete
        assertEquals(Status.NONE, FieldGrid.status(0, 0))
    }

    @Test
    fun buildsGridWithStatusesAndTotals() {
        val entries = listOf(
            entry("u1", "1", "1"), entry("u2", "1", "2"),
            entry("u3", "2", "1"), entry("u4", "2", "2"),
            entry("u5", null, "1")
        )
        val result = FieldGrid.build(entries, "row", "col", "plot", mapOf("u1" to 2, "u2" to 1), 2)
                as FieldGrid.Result.Ok

        assertEquals(listOf("1", "2"), result.rowValues)
        assertEquals(listOf("1", "2"), result.columnValues)
        assertEquals(4, result.cells.size)
        assertEquals(1, result.unplaced)

        val byId = result.cells.associateBy { it.uniqueIds.single() }
        assertEquals(Status.COMPLETE, byId.getValue("u1").status)
        assertEquals(Status.PARTIAL, byId.getValue("u2").status)
        assertEquals(Status.NONE, byId.getValue("u4").status)
        assertEquals(1 to 0, byId.getValue("u3").let { it.row to it.column })

        // totals count every entry, including the one without a position
        assertEquals(FieldGrid.Totals(complete = 1, partial = 1, none = 3), result.totals)
    }

    @Test
    fun entriesSharingAPositionAreGrouped() {
        val entries = listOf(entry("u1", "1", "1", "101"), entry("u2", "1", "1", "102"))
        val result = FieldGrid.build(entries, "row", "col", "plot", mapOf("u1" to 1), 1) as FieldGrid.Result.Ok

        val cell = result.cells.single()
        assertEquals(listOf("u1", "u2"), cell.uniqueIds)
        assertEquals("101 +1", cell.label)
        assertEquals(Status.PARTIAL, cell.status)
    }

    @Test
    fun labelFallsBackToUniqueId() {
        val entries = listOf(FieldGrid.Entry("u1", mapOf("row" to "1", "col" to "1")))
        val result = FieldGrid.build(entries, "row", "col", "plot", emptyMap(), 1) as FieldGrid.Result.Ok
        assertEquals("u1", result.cells.single().label)
    }

    @Test
    fun rejectsAxesWithTooManyValues() {
        val entries = (1..FieldGrid.MAX_AXIS_VALUES + 1).map { entry("u$it", "1", it.toString()) }
        val result = FieldGrid.build(entries, "row", "col", null, emptyMap(), 1)
        assertTrue(result is FieldGrid.Result.TooManyValues)
        assertEquals("col", (result as FieldGrid.Result.TooManyValues).attribute)
    }

    @Test
    fun emptyWhenNothingHasAPosition() {
        val result = FieldGrid.build(listOf(entry("u1", null, null)), "row", "col", null, emptyMap(), 1)
        assertEquals(FieldGrid.Result.Empty, result)
    }
}
