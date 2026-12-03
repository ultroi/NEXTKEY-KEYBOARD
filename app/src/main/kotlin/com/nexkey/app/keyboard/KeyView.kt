package com.nexkey.app.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View

/**
 * Halki custom key: rounded shape, shadow, hint aur pressed state.
 * Text badalne par layout dobara nahi hota, sirf redraw.
 * Keys ke beech ki jagah bhi touch area ka hissa hai.
 */
class KeyView(
    context: Context,
    private var fill: Int,
    private val textColor: Int,
    private val hintColor: Int,
    private val textSizeSp: Float
) : View(context) {

    private val density = resources.displayMetrics.density
    private val scaled = resources.displayMetrics.scaledDensity
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()

    var label: String = ""
        set(value) {
            if (field == value) return
            field = value
            contentDescription = if (value == "NEXKEY") "Space" else value
            invalidate()
        }

    var hint: String? = null

    init {
        isFocusable = true
        isClickable = true
    }

    /** Dusri row ke kinaare wali keys ke liye extra khali hissa (0..1). */
    var startFraction = 0f
    var endFraction = 0f

    fun setFill(color: Int) {
        if (fill == color) return
        fill = color
        invalidate()
    }

    /** Dikhne wali key ka center, glide typing ke liye. */
    fun visibleCenterX(): Float =
        (width * startFraction + width * (1f - endFraction)) / 2f

    fun visibleWidth(): Float = width * (1f - startFraction - endFraction)

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        box.set(
            width * startFraction + 2.5f * density,
            4f * density,
            width * (1f - endFraction) - 2.5f * density,
            height - 4f * density
        )
        val radius = 8f * density

        // Neeche halki shadow
        paint.color = Color.argb(70, 0, 0, 0)
        box.offset(0f, 1.5f * density)
        canvas.drawRoundRect(box, radius, radius, paint)
        box.offset(0f, -1.5f * density)

        paint.color = if (isPressed) blend(fill, textColor, 0.22f) else fill
        canvas.drawRoundRect(box, radius, radius, paint)

        paint.color = textColor
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = Typeface.DEFAULT
        paint.textSize = textSizeSp * scaled
        val maxWidth = box.width() - 4f * density
        val measured = paint.measureText(label)
        if (measured > maxWidth && measured > 0f) paint.textSize *= maxWidth / measured
        canvas.drawText(
            label, box.centerX(),
            box.centerY() - (paint.ascent() + paint.descent()) / 2f, paint)

        hint?.let {
            paint.color = hintColor
            paint.textSize = 10f * scaled
            paint.textAlign = Paint.Align.RIGHT
            canvas.drawText(it, box.right - 4f * density, box.top + 11f * density, paint)
        }
    }

    private fun blend(a: Int, b: Int, ratio: Float): Int {
        fun mix(x: Int, y: Int) = (x + (y - x) * ratio).toInt()
        return Color.rgb(
            mix(Color.red(a), Color.red(b)),
            mix(Color.green(a), Color.green(b)),
            mix(Color.blue(a), Color.blue(b)))
    }
}
