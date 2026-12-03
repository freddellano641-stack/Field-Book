package com.fieldbook.tracker.fieldui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextUtils
import android.text.TextPaint
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import kotlin.math.max
import kotlin.math.min

/**
 * Draws the field as a grid: one square per (row, column) position, colored by status
 * (complete, partial, no data) with the current entry outlined. Row and column values are drawn
 * along the top and left edges. Sized to its content, so it is placed inside scroll views.
 */
class FieldMapView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    companion object {
        val COLOR_COMPLETE = Color.rgb(67, 160, 71)
        val COLOR_PARTIAL = Color.rgb(255, 179, 0)
        val COLOR_NONE = Color.rgb(224, 224, 224)
        val COLOR_CURRENT = Color.rgb(21, 101, 192)

        private const val MIN_CELL_DP = 24f
        private const val MAX_CELL_DP = 120f
        private const val DEFAULT_CELL_DP = 52f
        private const val HEADER_DP = 36f
        private const val GAP_DP = 2f
    }

    fun interface OnCellClickListener {
        fun onCellClick(cell: FieldGrid.Cell)
    }

    private val density = resources.displayMetrics.density

    private var grid: FieldGrid.Result.Ok? = null
    private var cellsByPosition: Map<Pair<Int, Int>, FieldGrid.Cell> = emptyMap()
    private var currentUniqueId: String? = null

    /** When true the first row value is drawn at the bottom, like a field seen from its start. */
    var reverseRows = false
        set(value) {
            field = value
            invalidate()
        }

    var cellSizePx = DEFAULT_CELL_DP * density
        private set

    var onCellClickListener: OnCellClickListener? = null

    private val headerPx = HEADER_DP * density
    private val gapPx = GAP_DP * density

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val currentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
        color = COLOR_CURRENT
    }
    private val cellTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(33, 33, 33)
        textAlign = Paint.Align.CENTER
    }
    private val headerTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 12f * density
        color = Color.GRAY
    }
    private val rect = RectF()

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            cellAt(e.x, e.y)?.let { cell ->
                playSoundEffect(android.view.SoundEffectConstants.CLICK)
                onCellClickListener?.onCellClick(cell)
            }
            return true
        }
    })

    fun setGrid(result: FieldGrid.Result.Ok, currentUniqueId: String?) {
        grid = result
        cellsByPosition = result.cells.associateBy { it.row to it.column }
        this.currentUniqueId = currentUniqueId
        requestLayout()
        invalidate()
    }

    fun zoom(factor: Float) {
        cellSizePx = (cellSizePx * factor).coerceIn(MIN_CELL_DP * density, MAX_CELL_DP * density)
        requestLayout()
        invalidate()
    }

    /** Position of the current entry's cell, to scroll it into view. */
    fun currentCellCenter(): Pair<Float, Float>? {
        val id = currentUniqueId ?: return null
        val cell = grid?.cells?.firstOrNull { id in it.uniqueIds } ?: return null
        return (cellLeft(cell.column) + cellSizePx / 2) to (cellTop(cell.row) + cellSizePx / 2)
    }

    private fun rowCount() = grid?.rowValues?.size ?: 0
    private fun columnCount() = grid?.columnValues?.size ?: 0

    private fun displayRow(row: Int) = if (reverseRows) rowCount() - 1 - row else row

    private fun cellLeft(column: Int) = headerPx + column * cellSizePx
    private fun cellTop(row: Int) = headerPx + displayRow(row) * cellSizePx

    private fun cellAt(x: Float, y: Float): FieldGrid.Cell? {
        if (x < headerPx || y < headerPx) return null
        val column = ((x - headerPx) / cellSizePx).toInt()
        val shownRow = ((y - headerPx) / cellSizePx).toInt()
        if (column !in 0 until columnCount() || shownRow !in 0 until rowCount()) return null
        val row = if (reverseRows) rowCount() - 1 - shownRow else shownRow
        return cellsByPosition[row to column]
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = (headerPx + columnCount() * cellSizePx + gapPx).toInt()
        val height = (headerPx + rowCount() * cellSizePx + gapPx).toInt()
        setMeasuredDimension(
            resolveSize(max(width, suggestedMinimumWidth), widthMeasureSpec),
            resolveSize(max(height, suggestedMinimumHeight), heightMeasureSpec)
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val g = grid ?: return

        // headers: column values on top, row values on the left
        val headerBaseline = headerPx / 2 - (headerTextPaint.descent() + headerTextPaint.ascent()) / 2
        g.columnValues.forEachIndexed { i, value ->
            val cx = cellLeft(i) + cellSizePx / 2
            canvas.drawText(ellipsize(value, headerTextPaint, cellSizePx), cx, headerBaseline, headerTextPaint)
        }
        g.rowValues.forEachIndexed { i, value ->
            val cy = cellTop(i) + cellSizePx / 2 - (headerTextPaint.descent() + headerTextPaint.ascent()) / 2
            canvas.drawText(ellipsize(value, headerTextPaint, headerPx), headerPx / 2, cy, headerTextPaint)
        }

        cellTextPaint.textSize = min(14f * density, cellSizePx * 0.3f)
        val textOffset = -(cellTextPaint.descent() + cellTextPaint.ascent()) / 2

        g.cells.forEach { cell ->
            val left = cellLeft(cell.column)
            val top = cellTop(cell.row)
            rect.set(left + gapPx, top + gapPx, left + cellSizePx - gapPx, top + cellSizePx - gapPx)

            fillPaint.color = when (cell.status) {
                FieldGrid.Status.COMPLETE -> COLOR_COMPLETE
                FieldGrid.Status.PARTIAL -> COLOR_PARTIAL
                FieldGrid.Status.NONE -> COLOR_NONE
            }
            canvas.drawRoundRect(rect, 4f * density, 4f * density, fillPaint)

            if (currentUniqueId != null && currentUniqueId in cell.uniqueIds) {
                canvas.drawRoundRect(rect, 4f * density, 4f * density, currentPaint)
            }

            if (cellSizePx >= 32f * density) {
                canvas.drawText(
                    ellipsize(cell.label, cellTextPaint, cellSizePx - 4 * gapPx),
                    rect.centerX(), rect.centerY() + textOffset, cellTextPaint
                )
            }
        }
    }

    private fun ellipsize(text: String, paint: TextPaint, width: Float): String =
        TextUtils.ellipsize(text, paint, width, TextUtils.TruncateAt.END).toString()

    override fun onTouchEvent(event: MotionEvent): Boolean {
        return gestures.onTouchEvent(event) || super.onTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()
}
