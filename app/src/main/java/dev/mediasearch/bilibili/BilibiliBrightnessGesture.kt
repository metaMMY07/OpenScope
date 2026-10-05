package dev.mediasearch.bilibili

/** Window-only brightness; a small visible minimum prevents making playback unusably dark. */
object BilibiliBrightnessGesture {
    fun target(start: Float, verticalDelta: Float, height: Float): Float? {
        if (!start.isFinite() || start !in 0f..1f || !verticalDelta.isFinite() || !height.isFinite() || height <= 0f) return null
        return (start - (verticalDelta / height).coerceIn(-1f, 1f)).coerceIn(.05f, 1f)
    }
}
