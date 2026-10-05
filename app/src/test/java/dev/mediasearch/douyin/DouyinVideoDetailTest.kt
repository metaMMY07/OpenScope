package dev.mediasearch.douyin

import dev.mediasearch.bilibili.BilibiliPhonePolicy
import dev.mediasearch.core.*
import dev.mediasearch.reading.ReadingPolicy
import dev.mediasearch.library.LocalLibraryCodec
import org.json.JSONObject
import org.junit.Test
import kotlin.test.*

class DouyinVideoDetailTest {
    private val id = "7692362378063272891"
    private val item = SearchItem(id, Platform.DOUYIN, "search title", "", "search summary", "https://www.douyin.com/video/$id")
    private fun data() = JSONObject("""{"id":"$id","complete":true,"kind":"video","title":"真实标题","description":"真实简介",
        "durationMs":71401,"width":1080,"height":1920,"author":{"name":"作者"},
        "stats":{"likes":63000},"media":["https://v11-weba.douyinvod.com/video.mp4?transient=secret"]}""")

    @Test fun ordinaryDouyinRouteReplacesBothSizesWithoutChangingOtherTabletRoutes() {
        assertTrue(DouyinVideoPolicy.useNativeDetail(item))
        assertFalse(DouyinVideoPolicy.useNativeDetail(item.copy(id = "1234567890")))
        assertFalse(DouyinVideoPolicy.useNativeDetail(item.copy(platform = Platform.BILIBILI)))
        for (url in listOf("http://www.douyin.com/video/$id", "https://www.douyin.com.evil.test/video/$id",
            "https://evil@www.douyin.com/video/$id", "https://www.douyin.com:8443/video/$id", "https://www.douyin.com/user/$id"))
            assertNull(DouyinVideoPolicy.videoId(url))
        assertFalse(BilibiliPhonePolicy.usePhoneDetail(item.copy(platform = Platform.BILIBILI, url = "https://www.bilibili.com/video/BV1xx411c7mD"), 600))
        val zhihu = item.copy(platform = Platform.ZHIHU, url = "https://www.zhihu.com/question/123/answer/456")
        assertTrue(ReadingPolicy.usePhoneDetail(zhihu, 599))
        assertFalse(ReadingPolicy.usePhoneDetail(zhihu, 600))
        val xhs = item.copy(platform = Platform.XHS, url = "https://www.xiaohongshu.com/explore/64f1828d000000001e000123")
        assertFalse(ReadingPolicy.usePhoneDetail(xhs, 599))
        assertFalse(ReadingPolicy.usePhoneDetail(xhs, 600))
    }

    @Test fun signedAddressesStayNativeAndMissingMetricsStayAbsent() {
        val detail = DouyinVideoParser.parse(data(), item)
        assertEquals(1, detail.media.size)
        assertEquals(mapOf("likes" to 63000L), detail.item.metricCounts)
        assertNull(detail.item.views)
        assertEquals("作者", detail.item.author)
        assertEquals("真实简介", detail.item.summary)
        val dto = detail.toMap()
        assertFalse(dto.toString().contains("transient"))
        assertFalse(dto.toString().contains("secret"))
        assertFalse(dto.containsKey("media"))
        assertEquals("short", dto["presentation"])
    }

    @Test fun playbackCountsRoundTripThroughTheExistingLibrarySchema() {
        val detail = DouyinVideoParser.parse(data().put("stats", JSONObject("""{"likes":63000,"views":123456}""")), item)
        assertEquals(123456L, detail.item.views)
        assertFalse(detail.item.metricCounts.containsKey("views"))
        assertEquals(123456L, (detail.toMap()["stats"] as Map<*, *>)["views"])
        val encoded = LocalLibraryCodec.encode(emptyList(),
            listOf(LocalLibraryCodec.HistoryRecord(detail.item, 1791090720L)), emptyList())
        val restored = LocalLibraryCodec.decode(encoded).history.single().item
        assertEquals(detail.item, restored)
        val masked = DouyinVideoParser.parse(data().put("stats", JSONObject("""{"likes":63000,"views":0}""")), item)
        assertNull(masked.item.views)
        assertFalse((masked.toMap()["stats"] as Map<*, *>).containsKey("views"))
    }

    @Test fun wrongIdentityAndUnloadedDetailNeverTurnSearchSummaryIntoFullContent() {
        assertEquals(FailureKind.PARSE, assertFailsWith<PlatformException> {
            DouyinVideoParser.parse(data().put("id", "1234567890"), item)
        }.kind)
        assertEquals(FailureKind.PARSE, assertFailsWith<PlatformException> {
            DouyinVideoParser.parse(data().put("complete", false), item)
        }.kind)
        assertEquals(FailureKind.PARSE, assertFailsWith<PlatformException> {
            DouyinVideoParser.parse(data().put("title", "").put("description", ""), item)
        }.kind)
    }

    @Test fun explicitChallengeLoginAndGalleryGiveRecoverableTypedFailures() {
        for ((field, value, kind) in listOf(Triple("challenge", true, FailureKind.CHALLENGE),
            Triple("loginVisible", true, FailureKind.LOGIN_REQUIRED), Triple("kind", "image", FailureKind.UNSUPPORTED))) {
            assertEquals(kind, assertFailsWith<PlatformException> { DouyinVideoParser.parse(data().put(field, value), item) }.kind)
        }
    }

    @Test fun foreignAndBlobAddressesAreRejectedWithOfficialFallback() {
        for (url in listOf("http://v11-weba.douyinvod.com/a", "https://v11-weba.douyinvod.com.evil.test/a",
            "https://evil@v11-weba.douyinvod.com/a", "https://v11-weba.douyinvod.com:8443/a", "blob:https://www.douyin.com/a")) {
            assertNull(DouyinVideoPolicy.media(url))
        }
        val detail = DouyinVideoParser.parse(data().put("media", org.json.JSONArray(listOf("https://example.com/video.mp4"))), item)
        assertTrue(detail.media.isEmpty())
        assertNotNull(detail.notice)
    }

    @Test fun unknownCountsAndDimensionsAreNotCoercedToZeroOrOversizedLayouts() {
        val detail = DouyinVideoParser.parse(data().put("stats", JSONObject("""{"likes":null,"comments":-1,"favorites":"未知","shares":0}"""))
            .put("width", 100000).put("height", -1).put("publishedAt", 1791090720000L), item)
        assertEquals(mapOf("shares" to 0L), detail.item.metricCounts)
        assertNull(detail.width)
        assertNull(detail.height)
        assertEquals(1791090720L, detail.item.publishedAt)
    }

    @Test fun viewingDefaultUsesActualDurationOrShapeAndDefaultsUnknownToDetails() {
        assertEquals("short", DouyinVideoPolicy.presentation(71000, 1080, 1920))
        assertEquals("long", DouyinVideoPolicy.presentation(180000, 1080, 1920))
        assertEquals("long", DouyinVideoPolicy.presentation(71000, 1920, 1080))
        assertEquals("long", DouyinVideoPolicy.presentation(null, null, null))
    }

    @Test fun explicitJsonNullNeverAppearsAsVisibleText() {
        val detail = DouyinVideoParser.parse(data().put("notice", JSONObject.NULL)
            .put("author", JSONObject("""{"name":null,"description":null}""")), item)
        assertNull(detail.notice)
        assertEquals("", detail.item.author)
        assertEquals("", detail.authorDescription)
    }
}
