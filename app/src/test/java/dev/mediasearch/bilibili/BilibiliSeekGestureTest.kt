package dev.mediasearch.bilibili

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BilibiliSeekGestureTest {
    @Test fun `horizontal swipe advances or rewinds relative to the touch down position`() {
        assertEquals(90_000L, BilibiliSeekGesture.target(30_000, 600_000, 200f, 400f))
        assertEquals(10_000L, BilibiliSeekGesture.target(70_000, 600_000, -200f, 400f))
    }

    @Test fun `short videos use the full duration while targets never escape the timeline`() {
        assertEquals(7_500L, BilibiliSeekGesture.target(2_500, 10_000, 200f, 400f))
        assertEquals(0L, BilibiliSeekGesture.target(2_000, 10_000, -600f, 400f))
        assertEquals(10_000L, BilibiliSeekGesture.target(9_000, 10_000, 600f, 400f))
    }

    @Test fun `unknown and malformed timeline inputs are not seekable`() {
        assertNull(BilibiliSeekGesture.target(0, -1, 100f, 400f))
        assertNull(BilibiliSeekGesture.target(0, 10_000, Float.NaN, 400f))
        assertNull(BilibiliSeekGesture.target(0, 10_000, 100f, 0f))
        assertNull(BilibiliSeekGesture.totalDuration(listOf(10_000, -1)))
        assertNull(BilibiliSeekGesture.totalDuration(listOf(Long.MAX_VALUE, 1)))
        assertNull(BilibiliSeekGesture.globalPosition(listOf(10_000), 1, 0))
    }

    @Test fun `segmented media seeks to the right segment including boundaries and the end`() {
        val durations = listOf(10_000L, 20_000L)
        assertEquals(15_000L, BilibiliSeekGesture.globalPosition(durations, 1, 5_000))
        assertEquals(BilibiliSeekGesture.Destination(1, 0), BilibiliSeekGesture.destination(durations, 10_000))
        assertEquals(BilibiliSeekGesture.Destination(1, 20_000), BilibiliSeekGesture.destination(durations, 50_000))
        assertEquals(BilibiliSeekGesture.Destination(0, 0), BilibiliSeekGesture.destination(durations, -1))
    }

    @Test fun `an oversized media duration cannot overflow a gesture target`() {
        assertEquals(Long.MAX_VALUE, BilibiliSeekGesture.target(Long.MAX_VALUE - 50, Long.MAX_VALUE, 400f, 400f))
    }
}
