// SPDX-License-Identifier: GPL-3.0-or-later
package chromahub.rhythm.app.infrastructure.service

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.TypedValue
import android.view.View
import kotlin.math.ceil

internal data class OverlayTextStyle(
    val bold: Boolean = false,
    val outline: Boolean = false,
    val shadow: Boolean = false
)

internal enum class OverlayTarget(private val prefix: String, val defaults: OverlayTextStyle) {
    DESKTOP("", OverlayTextStyle(bold = true, outline = true)),
    STATUS("status_", OverlayTextStyle());

    fun saveTo(editor: SharedPreferences.Editor, style: OverlayTextStyle) = editor
        .putBoolean(prefix + "bold", style.bold)
        .putBoolean(prefix + "outline", style.outline)
        .putBoolean(prefix + "shadow", style.shadow)

    fun load(prefs: SharedPreferences) = OverlayTextStyle(
        prefs.getBoolean(prefix + "bold", defaults.bold),
        prefs.getBoolean(prefix + "outline", defaults.outline),
        prefs.getBoolean(prefix + "shadow", defaults.shadow)
    )
}

// One measured line per view. Never relayout the overlay during a sweep.
internal class OverlayLine(
    context: Context, sp: Int, color: Int, private val effects: OverlayTextStyle, private val sung: Int? = null
) : View(context) {
    private val metrics = resources.displayMetrics
    private val ink = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp.toFloat(), metrics)
        typeface = if (effects.bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        this.color = color
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 1.2f * metrics.density
    }
    private var original = ""
    private var row: StaticLayout? = null
    private var cursor = 0f
    private var progress = 0f
    val isOverflowing: Boolean get() = (row?.getLineWidth(0) ?: 0f) > width

    fun show(value: String, fraction: Float, character: Float = 0f): Boolean {
        val changed = original != value
        if (changed) {
            original = value
            val text = value.replace('\n', ' ').replace('\r', ' ').replace('\u2028', ' ').replace('\u2029', ' ')
            val desired = ceil(Layout.getDesiredWidth(text, ink)).toInt() + 2
            row = StaticLayout.Builder.obtain(text, 0, text.length, ink, desired)
                .setMaxLines(1).setIncludePad(true).build()
            requestLayout()
        }
        if (changed || cursor != character || (isOverflowing && progress != fraction)) invalidate()
        progress = fraction
        cursor = character
        return changed
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(resolveSize(row?.width ?: 0, widthMeasureSpec),
            resolveSize(row?.height ?: ink.fontMetricsInt.let { it.bottom - it.top }, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val layout = row ?: return
        if (original.isEmpty()) return
        val w = layout.getLineWidth(0)
        val rtl = layout.getParagraphDirection(0) < 0
        val left = layout.getLineLeft(0)
        val x = OverlayMotion.origin(width.toFloat(), w, progress, rtl) - left
        val save = canvas.save()
        canvas.clipRect(0, 0, width, height)
        canvas.translate(x, 0f)
        // Cast one shadow for the whole line, never for the clipped highlight.
        if (effects.shadow) ink.setShadowLayer(2f * metrics.density, 0f, metrics.density, 0xDD000000.toInt())
        if (effects.outline) {
            val fill = ink.color
            ink.color = 0xBB000000.toInt()
            ink.style = Paint.Style.STROKE
            layout.draw(canvas)
            ink.style = Paint.Style.FILL
            ink.color = fill
            if (effects.shadow) ink.clearShadowLayer()
        }
        layout.draw(canvas)
        if (effects.shadow && !effects.outline) ink.clearShadowLayer()
        if (sung != null && cursor > 0f) {
            val start = cursor.toInt().coerceIn(0, original.length)
            val a = layout.getPrimaryHorizontal(start)
            val b = layout.getPrimaryHorizontal((start + 1).coerceAtMost(original.length))
            val edge = a + (b - a) * (cursor - start)
            if (rtl) canvas.clipRect(edge, 0f, left + w, height.toFloat())
            else canvas.clipRect(left, 0f, edge, height.toFloat())
            val originalColor = ink.color
            ink.color = sung
            layout.draw(canvas)
            ink.color = originalColor
        }
        canvas.restoreToCount(save)
    }
}
