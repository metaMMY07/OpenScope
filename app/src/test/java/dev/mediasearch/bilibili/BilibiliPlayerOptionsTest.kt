package dev.mediasearch.bilibili

import dev.mediasearch.core.FailureKind
import dev.mediasearch.core.HttpResponse
import dev.mediasearch.core.HttpTransport
import dev.mediasearch.core.PlatformException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BilibiliPlayerOptionsTest {
    @Test
    fun `brightness follows vertical direction and clamps to a visible window range`() {
        assertEquals(.75f, BilibiliBrightnessGesture.target(.5f, -25f, 100f))
        assertEquals(.25f, BilibiliBrightnessGesture.target(.5f, 25f, 100f))
        assertEquals(1f, BilibiliBrightnessGesture.target(.5f, -500f, 100f))
        assertEquals(.05f, BilibiliBrightnessGesture.target(.5f, 500f, 100f))
    }

    @Test
    fun `brightness rejects invalid dimensions or non finite motion`() {
        assertNull(BilibiliBrightnessGesture.target(Float.NaN, 0f, 100f))
        assertNull(BilibiliBrightnessGesture.target(-1f, 0f, 100f))
        assertNull(BilibiliBrightnessGesture.target(2f, 0f, 100f))
        assertNull(BilibiliBrightnessGesture.target(.5f, Float.POSITIVE_INFINITY, 100f))
        assertNull(BilibiliBrightnessGesture.target(.5f, 0f, 0f))
        assertNull(BilibiliBrightnessGesture.target(.5f, 0f, Float.NaN))
    }

    @Test
    fun `vertical gesture maps upward to louder and downward to quieter`() {
        assertEquals(65, BilibiliVolumeGesture.target(start = 40, maximum = 100, verticalDelta = -25f, height = 100f))
        assertEquals(15, BilibiliVolumeGesture.target(start = 40, maximum = 100, verticalDelta = 25f, height = 100f))
    }

    @Test
    fun `volume gesture clamps at both ends and accepts exact limits`() {
        assertEquals(100, BilibiliVolumeGesture.target(40, 100, -100f, 100f))
        assertEquals(0, BilibiliVolumeGesture.target(40, 100, 100f, 100f))
        assertEquals(100, BilibiliVolumeGesture.target(40, 100, -500f, 100f))
        assertEquals(0, BilibiliVolumeGesture.target(40, 100, 500f, 100f))
        assertEquals(0, BilibiliVolumeGesture.target(0, 100, 20f, 100f))
        assertEquals(100, BilibiliVolumeGesture.target(100, 100, -20f, 100f))
    }

    @Test
    fun `volume gesture rejects invalid ranges and non finite inputs`() {
        assertNull(BilibiliVolumeGesture.target(0, 0, 0f, 100f))
        assertNull(BilibiliVolumeGesture.target(0, -1, 0f, 100f))
        assertNull(BilibiliVolumeGesture.target(-1, 100, 0f, 100f))
        assertNull(BilibiliVolumeGesture.target(101, 100, 0f, 100f))
        assertNull(BilibiliVolumeGesture.target(40, 100, 0f, 0f))
        assertNull(BilibiliVolumeGesture.target(40, 100, 0f, -1f))
        assertNull(BilibiliVolumeGesture.target(40, 100, 0f, Float.NaN))
        assertNull(BilibiliVolumeGesture.target(40, 100, 0f, Float.POSITIVE_INFINITY))
        assertNull(BilibiliVolumeGesture.target(40, 100, Float.NaN, 100f))
        assertNull(BilibiliVolumeGesture.target(40, 100, Float.POSITIVE_INFINITY, 100f))
        assertNull(BilibiliVolumeGesture.target(40, 100, Float.NEGATIVE_INFINITY, 100f))
    }

    @Test
    fun `danmaku parser keeps scrolling top and bottom comments sorted with decoded text`() {
        val xml = """<i>
            <d p="1.25,1,25,16711935,1700000000,0,0,0">滚动 &amp; &lt;标签&gt; &#x1F600;</d>
            <d p="3,4,25,255,1700000000,0,0,0">底部</d>
            <d p="2,5,25,65280,1700000000,0,0,0">顶部 &quot;弹幕&quot;</d>
        </i>"""

        val comments = BilibiliDanmakuParser.parse(xml)

        assertEquals(3, comments.size)
        assertEquals(BilibiliDanmaku(1_250, 1, 0xff00ff, "滚动 & <标签> 😀"), comments[0])
        assertEquals(BilibiliDanmaku(2_000, 5, 0x00ff00, "顶部 \"弹幕\""), comments[1])
        assertEquals(BilibiliDanmaku(3_000, 4, 0x0000ff, "底部"), comments[2])
    }

    @Test
    fun `danmaku parser skips advanced modes and malformed p fields`() {
        val xml = """<i>
            <d p="1,2,25,16777215,0,0,0,0">高级模式</d>
            <d p="1,6,25,16777215,0,0,0,0">高级模式二</d>
            <d p="nope,1,25,1,0,0,0,0">坏时刻</d>
            <d p="NaN,1,25,1,0,0,0,0">非有限时刻</d>
            <d p="-1,1,25,1,0,0,0,0">负时刻</d>
            <d p="604800,1,25,1,0,0,0,0">越界时刻</d>
            <d p="1,3,25,1,0,0,0,0">不支持的模式</d>
            <d p="1,1,25,16777216,0,0,0,0">颜色越界</d>
            <d p="1,1,25,-1,0,0,0,0">负颜色</d>
            <d p="1,1,25,1">字段不足</d>
            <d p="1,1,25,nope,0,0,0,0">坏颜色字段</d>
            <d p="1,1,25,1,0,0,0,0">   </d>
            <d p="0.5,1,25,1,0,0,0,0">保留项</d>
        </i>"""

        val comments = BilibiliDanmakuParser.parse(xml)

        assertEquals(listOf(BilibiliDanmaku(500, 1, 1, "保留项")), comments)
    }

    @Test
    fun `danmaku parser rejects doctype and external entity documents`() {
        val maliciousXml = listOf(
            """<!DOCTYPE i [<!ENTITY xxe SYSTEM "file:///etc/passwd">]><i><d p="1,1,25,1">&xxe;</d></i>""",
            """<!DOCTYPE i SYSTEM "https://example.invalid/danmaku.dtd"><i/>""",
            """<!ENTITY xxe "expanded"><i/>"""
        )

        for (xml in maliciousXml) {
            val error = assertFailsWith<PlatformException> { BilibiliDanmakuParser.parse(xml) }
            assertEquals(FailureKind.PARSE, error.kind)
        }
    }

    @Test
    fun `playback sends requested quality instead of fixed default`() = runTest {
        for (quality in listOf(32, 80)) {
            val transport = QueueTransport(HttpResponse(200, playbackResponse))

            BilibiliDetailClient(transport).playback("BV1abcde1234", cid = 9001, quality = quality)

            val query = transport.urls.single().substringAfter('?').split('&').associate {
                val pair = it.split('=', limit = 2)
                pair[0] to pair.getOrElse(1) { "" }
            }
            assertEquals(quality.toString(), query["qn"])
            assertTrue(query["qn"] != "64")
        }
    }

    @Test
    fun `invalid playback quality is rejected without a request`() = runTest {
        for (quality in listOf(Int.MIN_VALUE, 0, 128, Int.MAX_VALUE)) {
            val transport = QueueTransport()

            val error = assertFailsWith<PlatformException> {
                BilibiliDetailClient(transport).playback("BV1abcde1234", cid = 9001, quality = quality)
            }

            assertEquals(FailureKind.UNSUPPORTED, error.kind)
            assertTrue(transport.urls.isEmpty())
        }
    }

    @Test
    fun `danmaku fetch uses the fixed API cid and parses the returned XML`() = runTest {
        val transport = QueueTransport(
            HttpResponse(200, """<i><d p="7.5,1,25,16777215,0,0,0,0">来自接口</d></i>""")
        )

        val comments = BilibiliDetailClient(transport).danmaku(cid = 9002)

        assertEquals("https://api.bilibili.com/x/v1/dm/list.so?oid=9002", transport.urls.single())
        assertEquals(listOf(BilibiliDanmaku(7_500, 1, 0xffffff, "来自接口")), comments)
    }

    @Test
    fun `invalid danmaku cid is rejected without a request`() = runTest {
        for (cid in listOf(0L, -1L, Long.MIN_VALUE)) {
            val transport = QueueTransport()

            val error = assertFailsWith<PlatformException> { BilibiliDetailClient(transport).danmaku(cid) }

            assertEquals(FailureKind.UNSUPPORTED, error.kind)
            assertTrue(transport.urls.isEmpty())
        }
    }

    @Test
    fun `danmaku HTTP failures keep their classifications`() = runTest {
        val expectedKinds = listOf(
            401 to FailureKind.LOGIN_REQUIRED,
            403 to FailureKind.CHALLENGE,
            412 to FailureKind.RATE_LIMITED,
            429 to FailureKind.RATE_LIMITED,
            400 to FailureKind.PARSE,
            404 to FailureKind.NETWORK,
            500 to FailureKind.NETWORK
        )

        for ((status, expectedKind) in expectedKinds) {
            val client = BilibiliDetailClient(QueueTransport(HttpResponse(status, "")))
            val error = assertFailsWith<PlatformException> { client.danmaku(cid = 9001) }
            assertEquals(expectedKind, error.kind, "HTTP $status")
        }
    }

    private class QueueTransport(vararg private val responses: HttpResponse) : HttpTransport {
        val urls = mutableListOf<String>()
        private var index = 0

        override suspend fun get(url: String, headers: Map<String, String>): HttpResponse {
            urls += url
            return responses.getOrNull(index++) ?: error("Unexpected request: $url")
        }
    }

    private companion object {
        const val playbackResponse = """{"code":0,"data":{"quality":80,"durl":[{"length":1000,"size":20,"url":"https://cdn.example/video.mp4"}]}}"""
    }
}
