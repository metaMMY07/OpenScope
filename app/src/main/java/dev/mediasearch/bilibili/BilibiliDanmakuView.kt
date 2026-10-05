package dev.mediasearch.bilibili

import android.content.Context
import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View

/** A bounded, touch-transparent overlay using the player's clock, including seeks and speed changes. */
@SuppressLint("ViewConstructor") // Programmatic overlay: player clock callbacks are required.
class BilibiliDanmakuView(context: Context, private val position: () -> Long, private val playing: () -> Boolean) : View(context) {
    private var items = emptyList<BilibiliDanmaku>()
    private var enabled = false
    private val occupied = BooleanArray(8)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 18 * resources.displayMetrics.scaledDensity }
    init { isClickable = false; isFocusable = false; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    fun update(values: List<BilibiliDanmaku>, show: Boolean) { items = values; enabled = show; invalidate() }
    fun refresh() { if (enabled) invalidate() }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!enabled || items.isEmpty()) return
        val now = position()
        var low = 0
        var high = items.size
        val earliest = (now - 8000).coerceAtLeast(0)
        while (low < high) {
            val middle = (low + high) / 2
            if (items[middle].timeMs < earliest) low = middle + 1 else high = middle
        }
        occupied.fill(false)
        val density = resources.displayMetrics.density
        val line = (paint.textSize * 1.45f).coerceAtMost(height / 8f)
        canvas.save(); canvas.clipRect(0, 0, width, height)
        for (i in low until items.size) {
            val item = items[i]
            if (item.timeMs > now) break
            val age = now - item.timeMs
            if (age >= if (item.mode == 1) 8000 else 4500) continue
            val lane = when (item.mode) { 4 -> 7; 5 -> 6; else -> i % 6 }
            if (occupied[lane]) continue
            occupied[lane] = true
            val length = paint.measureText(item.text)
            val x = if (item.mode == 1) width - (width + length) * age / 8000f else (width - length) / 2
            val y = if (item.mode == 4) height - maxOf(100 * density, line) else line * (if (item.mode == 5) 1 else lane + 1)
            paint.style = Paint.Style.STROKE; paint.strokeWidth = 2.2f * density; paint.color = Color.BLACK
            canvas.drawText(item.text, x, y.coerceAtLeast(line), paint)
            paint.style = Paint.Style.FILL; paint.color = item.color or 0xff000000.toInt()
            canvas.drawText(item.text, x, y.coerceAtLeast(line), paint)
        }
        canvas.restore()
        if (playing() && isShown) postInvalidateOnAnimation()
    }
}
