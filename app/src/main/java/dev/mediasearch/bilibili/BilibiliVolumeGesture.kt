package dev.mediasearch.bilibili

import kotlin.math.roundToInt

object BilibiliVolumeGesture {
    fun target(start: Int, maximum: Int, verticalDelta: Float, height: Float): Int? {
        if (maximum <= 0 || start !in 0..maximum || height <= 0 || !height.isFinite() || !verticalDelta.isFinite()) return null
        return (start - (verticalDelta / height).coerceIn(-1f, 1f) * maximum).roundToInt().coerceIn(0, maximum)
    }
}
