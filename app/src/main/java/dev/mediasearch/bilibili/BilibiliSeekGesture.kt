package dev.mediasearch.bilibili

import kotlin.math.roundToLong

/** A screen-width swipe covers at most two minutes; short videos use their whole duration. */
internal object BilibiliSeekGesture {
    data class Destination(val index: Int, val positionMs: Long)

    fun totalDuration(durations: List<Long>): Long? {
        if (durations.isEmpty()) return null
        var total = 0L
        for (duration in durations) {
            if (duration <= 0 || Long.MAX_VALUE - total < duration) return null
            total += duration
        }
        return total
    }

    fun globalPosition(durations: List<Long>, index: Int, positionMs: Long): Long? {
        totalDuration(durations) ?: return null
        if (index !in durations.indices) return null
        return durations.take(index).sum() + positionMs.coerceIn(0, durations[index])
    }

    fun target(startMs: Long, durationMs: Long, distancePx: Float, widthPx: Float): Long? {
        if (durationMs <= 0 || !distancePx.isFinite() || !widthPx.isFinite() || widthPx <= 0) return null
        val span = minOf(durationMs, 120_000L)
        val fraction = (distancePx.toDouble() / widthPx).coerceIn(-1.0, 1.0)
        val delta = (fraction * span).roundToLong()
        val start = startMs.coerceIn(0, durationMs)
        // Avoid overflow even with a malformed duration from a media timeline.
        return if (delta >= 0) start + minOf(delta, durationMs - start) else maxOf(0, start + delta)
    }

    fun destination(durations: List<Long>, positionMs: Long): Destination? {
        val total = totalDuration(durations) ?: return null
        var remaining = positionMs.coerceIn(0, total)
        for ((index, duration) in durations.withIndex()) {
            if (remaining < duration || index == durations.lastIndex) return Destination(index, remaining)
            remaining -= duration
        }
        return null
    }
}
