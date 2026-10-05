package dev.mediasearch.bilibili

import dev.mediasearch.core.FailureKind
import dev.mediasearch.core.HttpResponse
import dev.mediasearch.core.HttpTransport
import dev.mediasearch.core.PlatformException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BilibiliDetailClientTest {
    @Test
    fun `detail parses multiple pages and leaves missing counts null`() = runTest {
        val transport = QueueTransport(
            HttpResponse(
                200,
                """{"code":0,"data":{"bvid":"BV1abcde1234","aid":123456,"cid":9001,
                    "title":"多P 视频","desc":"简介","pic":"//i0.hdslb.com/cover.jpg",
                    "duration":321,"pubdate":1700000000,
                    "owner":{"mid":42,"name":"作者","face":"//i0.hdslb.com/avatar.jpg"},
                    "stat":{"view":100,"coin":4,"favorite":0,"share":2,"reply":7,"danmaku":null},
                    "pages":[{"cid":9001,"page":1,"part":"第一P","duration":123},
                             {"cid":9002,"page":2,"part":"第二P","duration":198}]}}"""
            )
        )

        val detail = BilibiliDetailClient(transport).detail("BV1abcde1234")
        val author = detail["author"] as Map<String, Any?>
        val stats = detail["stats"] as Map<String, Any?>
        val pages = detail["pages"] as List<Map<String, Any?>>

        assertEquals("BV1abcde1234", detail["bvid"])
        assertEquals(123456L, detail["aid"])
        assertEquals(321L, detail["duration"])
        assertEquals(1_700_000_000L, detail["publishedAt"])
        assertEquals("https://i0.hdslb.com/cover.jpg", detail["cover"])
        assertEquals("作者", author["name"])
        assertEquals("https://i0.hdslb.com/avatar.jpg", author["avatar"])
        assertEquals(100L, stats["views"])
        assertNull(stats["likes"])
        assertEquals(0L, stats["favorites"])
        assertNull(stats["danmaku"])
        assertEquals(listOf(9001L, 9002L), pages.map { it["cid"] })
        assertEquals(listOf("第一P", "第二P"), pages.map { it["title"] })
        assertTrue(transport.urls.single().endsWith("/x/web-interface/view?bvid=BV1abcde1234"))
        assertTrue(transport.headers.single().keys.none { it.equals("Cookie", ignoreCase = true) })
    }

    @Test
    fun `detail accepts av and numeric aids while rejecting malformed ids`() = runTest {
        val transport = QueueTransport(
            detailResponse(bvid = "BV1abcde1234", aid = 77),
            detailResponse(bvid = "BV1abcde1234", aid = 77)
        )
        val client = BilibiliDetailClient(transport)

        client.detail("av77")
        client.detail("77")

        assertTrue(transport.urls[0].endsWith("?aid=77"))
        assertTrue(transport.urls[1].endsWith("?aid=77"))
        val invalid = QueueTransport()
        val error = assertFailsWith<PlatformException> { BilibiliDetailClient(invalid).detail("https://bilibili.com/video/BV1abcde1234") }
        assertEquals(FailureKind.UNSUPPORTED, error.kind)
        assertEquals(0, invalid.urls.size)
    }

    @Test
    fun `related returns search item fields and parses duration`() = runTest {
        val transport = QueueTransport(
            HttpResponse(
                200,
                """{"code":0,"data":[{"bvid":"BV1abcde1234","aid":77,"title":"推荐视频",
                    "pic":"//i0.hdslb.com/related.jpg","duration":"03:12",
                    "owner":{"name":"推荐作者"},"stat":{"view":42,"reply":3}}]}"""
            )
        )

        val item = BilibiliDetailClient(transport).related("BV1abcde1234").single()

        assertEquals("BV1abcde1234", item["id"])
        assertEquals("推荐作者", item["author"])
        assertEquals("https://i0.hdslb.com/related.jpg", item["cover"])
        assertEquals(192L, item["duration"])
        assertEquals(42L, item["views"])
        assertEquals(3L, item["comments"])
        assertEquals("https://www.bilibili.com/video/BV1abcde1234", item["url"])
    }

    @Test
    fun `comments page metadata and child reply counts are preserved`() = runTest {
        val transport = QueueTransport(
            HttpResponse(
                200,
                """{"code":0,"data":{"page":{"num":2,"size":20,"count":45},"replies":[
                    {"rpid":900,"like":11,"ctime":1700000001,"rcount":2,
                     "member":{"uname":"评论者","avatar":"//i0.hdslb.com/user.jpg"},
                     "content":{"message":"纯文本 @用户 [doge]","members":[]},
                     "replies":[{"rpid":901,"content":{"message":"子回复"}}]}]}}"""
            )
        )

        val result = BilibiliDetailClient(transport).comments(aid = 77, page = 2)
        val item = (result["items"] as List<Map<String, Any?>>).single()

        assertEquals(2, result["page"])
        assertEquals(true, result["hasMore"])
        assertEquals(900L, item["id"])
        assertEquals("评论者", item["author"])
        assertEquals("https://i0.hdslb.com/user.jpg", item["avatar"])
        assertEquals("纯文本 @用户 [doge]", item["message"])
        assertEquals(11L, item["likes"])
        assertEquals(1_700_000_001L, item["publishedAt"])
        assertEquals(2L, item["replies"])
        assertTrue(transport.urls.single().contains("?type=1&oid=77&pn=2&ps=20&sort=2"))
    }

    @Test
    fun `comments empty last page is successful and invalid pagination is rejected`() = runTest {
        val empty = QueueTransport(
            HttpResponse(200, """{"code":0,"data":{"page":{"num":3,"size":20,"count":41},"replies":null}}""")
        )
        val result = BilibiliDetailClient(empty).comments(aid = 77, page = 3)
        assertEquals(emptyList<Any?>(), result["items"])
        assertEquals(false, result["hasMore"])

        val noRequest = QueueTransport()
        val error = assertFailsWith<PlatformException> {
            BilibiliDetailClient(noRequest).comments(aid = 77, page = 0)
        }
        assertEquals(FailureKind.UNSUPPORTED, error.kind)
        assertEquals(0, noRequest.urls.size)
    }

    @Test
    fun `playback returns ordinary durl segments qualities and duration`() = runTest {
        val transport = QueueTransport(
            HttpResponse(
                200,
                """{"code":0,"data":{"quality":64,"accept_quality":[80,64],
                    "accept_description":["1080P","720P"],"timelength":3000,
                    "durl":[{"length":1000,"size":20,"url":"https://cdn.example/one.mp4",
                              "backup_url":["https://backup.example/one.mp4"]},
                             {"length":2000,"size":30,"url":"https://cdn.example/two.mp4","backup_url":[]}]}}"""
            )
        )

        val playback = BilibiliDetailClient(transport).playback("BV1abcde1234", cid = 9001)
        val segments = playback["segments"] as List<Map<String, Any?>>
        val qualities = playback["qualities"] as List<Map<String, Any?>>

        assertEquals(64L, playback["quality"])
        assertEquals(3000L, playback["durationMs"])
        assertEquals(2, segments.size)
        assertEquals("https://cdn.example/one.mp4", segments[0]["url"])
        assertEquals(listOf("https://backup.example/one.mp4"), segments[0]["backupUrls"])
        assertEquals(1000L, segments[0]["durationMs"])
        assertEquals(30L, segments[1]["size"])
        assertEquals(80L, qualities[0]["id"])
        assertEquals("1080P", qualities[0]["label"])
        assertTrue(transport.urls.single().contains("?bvid=BV1abcde1234&cid=9001&qn=64&fnval=0&fourk=0"))
    }

    @Test
    fun `playback accepts a single segment and derives duration from its reported length`() = runTest {
        val transport = QueueTransport(
            HttpResponse(
                200,
                """{"code":0,"data":{"durl":[{"length":41,"size":12,
                    "url":"https://cdn.example/only.mp4","backup_url":[]}]}}"""
            )
        )

        val playback = BilibiliDetailClient(transport).playback("BV1abcde1234", cid = 9001)

        assertEquals(null, playback["quality"])
        assertEquals(emptyList<Any?>(), playback["qualities"])
        assertEquals(41L, playback["durationMs"])
        assertEquals(1, (playback["segments"] as List<*>).size)
    }

    @Test
    fun `playback without durl is unsupported and does not select dash`() = runTest {
        val transport = QueueTransport(HttpResponse(200, """{"code":0,"data":{"dash":{"video":[]}}}"""))

        val error = assertFailsWith<PlatformException> {
            BilibiliDetailClient(transport).playback("BV1abcde1234", cid = 9001)
        }

        assertEquals(FailureKind.UNSUPPORTED, error.kind)
    }

    @Test
    fun `HTTP and business errors retain distinct classifications`() = runTest {
        val login = QueueTransport(HttpResponse(200, """{"code":-101,"message":"登录失效"}"""))
        assertEquals(
            FailureKind.LOGIN_REQUIRED,
            assertFailsWith<PlatformException> { BilibiliDetailClient(login).detail("BV1abcde1234") }.kind
        )

        val businessChallenge = QueueTransport(HttpResponse(200, """{"code":-352,"message":"风控校验失败"}"""))
        assertEquals(
            FailureKind.CHALLENGE,
            assertFailsWith<PlatformException> {
                BilibiliDetailClient(businessChallenge).detail("BV1abcde1234")
            }.kind
        )

        val challenge = QueueTransport(HttpResponse(200, """{"code":0,"data":{"v_voucher":"verify"}}"""))
        assertEquals(
            FailureKind.CHALLENGE,
            assertFailsWith<PlatformException> { BilibiliDetailClient(challenge).detail("BV1abcde1234") }.kind
        )

        for (status in listOf(412, 429)) {
            val rateLimit = QueueTransport(HttpResponse(status, "{}"))
            assertEquals(
                FailureKind.RATE_LIMITED,
                assertFailsWith<PlatformException> {
                    BilibiliDetailClient(rateLimit).detail("BV1abcde1234")
                }.kind
            )
        }
    }

    @Test
    fun `transport cancellation propagates`() = runTest {
        val cancelled = object : HttpTransport {
            override suspend fun get(url: String, headers: Map<String, String>): HttpResponse {
                throw CancellationException("cancelled")
            }
        }

        assertFailsWith<CancellationException> {
            BilibiliDetailClient(cancelled).detail("BV1abcde1234")
        }
    }

    private fun detailResponse(bvid: String, aid: Long) = HttpResponse(
        200,
        """{"code":0,"data":{"bvid":"$bvid","aid":$aid,"title":"视频"}}"""
    )

    private class QueueTransport(vararg private val responses: HttpResponse) : HttpTransport {
        val urls = mutableListOf<String>()
        val headers = mutableListOf<Map<String, String>>()
        private var index = 0

        override suspend fun get(url: String, headers: Map<String, String>): HttpResponse {
            urls += url
            this.headers += headers
            return responses.getOrNull(index++) ?: error("Unexpected request: $url")
        }
    }
}
