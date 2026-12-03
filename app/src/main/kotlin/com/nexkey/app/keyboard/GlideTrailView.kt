package com.nexkey.app.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View

/**
 * Glide typing ke waqt finger ke peeche chalne wali trail. Keyboard ke upar overlay hota hai
 * aur touch nahi leta. Points screen coordinates mein aate hain.
 */
class GlideTrailView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
    private val origin = IntArray(2)
    private val points = ArrayList<Float>()

    var color: Int = 0xFF9B7BFF.toInt()

    init {
        isClickable = false
        isFocusable = false
    }

    fun add(x: Float, y: Float) {
        points.add(x)
        points.add(y)
        // Sirf haal ka hissa dikhta hai, comet jaisi trail.
        while (points.size > MAX_POINTS * 2) {
            points.removeAt(0)
            points.removeAt(0)
        }
        invalidate()
    }

    fun clear() {
        if (points.isEmpty()) return
        points.clear()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (points.size < 4) return
        getLocationOnScreen(origin)
        val ox = origin[0].toFloat()
        val oy = origin[1].toFloat()

        // Smooth curve: har point control point, beech ke midpoints se guzarti hai.
        path.rewind()
        var px = points[0] - ox
        var py = points[1] - oy
        path.moveTo(px, py)
        var i = 2
        while (i < points.size) {
            val x = points[i] - ox
            val y = points[i + 1] - oy
            path.quadTo(px, py, (px + x) / 2f, (py + y) / 2f)
            px = x
            py = y
            i += 2
        }
        path.lineTo(px, py)

        paint.color = color
        paint.alpha = 90
        paint.strokeWidth = 9f * density
        canvas.drawPath(path, paint)
        paint.alpha = 220
        paint.strokeWidth = 4f * density
        canvas.drawPath(path, paint)
    }

    private companion object {
        const val MAX_POINTS = 60
    }
}