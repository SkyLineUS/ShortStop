package com.example.shortformblocker

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View

// line chart with 7 points (sun-sat) comparing this week (blue) to last week (gray)
// each point sits in the middle of 1/7th of the width so it lines up with the day labels under it
// null values = no data yet (like days later this week) and just don't get drawn
class UsageChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var thisWeek: List<Long?> = emptyList()
    private var lastWeek: List<Long?> = emptyList()

    // convert dp/sp to pixels so the chart looks the same size on every screen
    private fun dp(value: Float) =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics)

    private fun sp(value: Float) =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, resources.displayMetrics)

    // paints = the styles used for drawing (colors match the legend in fragment_metrics.xml)
    private val thisWeekPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2196F3")
        style = Paint.Style.STROKE
        strokeWidth = dp(3f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val lastWeekPaint = Paint(thisWeekPaint).apply {
        color = Color.parseColor("#C4C4C4")
    }
    private val thisWeekDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = thisWeekPaint.color
        style = Paint.Style.FILL
    }
    private val lastWeekDotPaint = Paint(thisWeekDotPaint).apply {
        color = lastWeekPaint.color
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E0E0E0")
        strokeWidth = dp(1f)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#555555")
        textSize = sp(10f)
        textAlign = Paint.Align.CENTER
    }
    private val emptyPaint = Paint(labelPaint).apply {
        color = Color.parseColor("#707070")
        textSize = sp(14f)
    }

    // call this with 7 values each (sun-sat, in ms) to update the chart
    fun setData(thisWeek: List<Long?>, lastWeek: List<Long?>) {
        this.thisWeek = thisWeek
        this.lastWeek = lastWeek
        contentDescription = buildDescription() // so screen readers can read the numbers
        invalidate() // tells android to redraw the view
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()

        // leave room at the top for the value labels above the points
        val topPad = labelPaint.textSize + dp(10f)
        val bottomPad = dp(6f)
        val chartHeight = h - topPad - bottomPad

        // 3 light grid lines (top, middle, bottom)
        for (i in 0..2) {
            val y = topPad + chartHeight * i / 2f
            canvas.drawLine(0f, y, w, y, gridPaint)
        }

        // no data
        val allValues = (thisWeek + lastWeek).filterNotNull()
        if (allValues.none { it > 0 }) {
            canvas.drawText("No usage recorded yet", w / 2f, topPad + chartHeight / 2f, emptyPaint)
            return
        }

        // the biggest value reaches the top of the chart
        // set to at least 15 min so that doesn't fill the whole chart
        val maxValue = maxOf(allValues.max(), 15 * 60_000L).toFloat()

        // turn a day index / time into a spot on the screen
        fun x(i: Int) = w * (i + 0.5f) / 7f
        fun y(v: Long) = topPad + chartHeight * (1f - v / maxValue)

        // last week first so this week draws on top of it
        drawLine(canvas, lastWeek, lastWeekPaint, lastWeekDotPaint, ::x, ::y)
        drawLine(canvas, thisWeek, thisWeekPaint, thisWeekDotPaint, ::x, ::y)

        // time labels above this week's points, e.g. "1h 5m"
        thisWeek.forEachIndexed { i, v ->
            if (v != null) {
                canvas.drawText(UsageStatsHelper.formatDuration(v), x(i), y(v) - dp(7f), labelPaint)
            }
        }
    }

    // draws one week as a line with a dot on each day
    private fun drawLine(
        canvas: Canvas,
        values: List<Long?>,
        linePaint: Paint,
        dotPaint: Paint,
        x: (Int) -> Float,
        y: (Long) -> Float
    ) {
        val path = Path()
        var started = false
        values.forEachIndexed { i, v ->
            // a null breaks the line, the next real value starts a new piece
            if (v == null) {
                started = false
                return@forEachIndexed
            }
            if (!started) path.moveTo(x(i), y(v)) else path.lineTo(x(i), y(v))
            started = true
        }
        canvas.drawPath(path, linePaint)

        values.forEachIndexed { i, v ->
            if (v != null) canvas.drawCircle(x(i), y(v), dp(3.5f), dotPaint)
        }
    }

    // text version of the chart for accessibility (talkback)
    private fun buildDescription(): String {
        val days = listOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")
        return days.indices.joinToString(", ", prefix = "Weekly screen time chart. ") { i ->
            val now = thisWeek.getOrNull(i)?.let { UsageStatsHelper.formatDuration(it) } ?: "no data"
            val prev = lastWeek.getOrNull(i)?.let { UsageStatsHelper.formatDuration(it) } ?: "no data"
            "${days[i]}: $now this week, $prev last week"
        }
    }
}
