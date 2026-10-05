package dev.mediasearch.reading

import dev.mediasearch.core.Platform
import dev.mediasearch.core.SearchItem
import kotlin.test.*
import org.junit.Test

class ReadingPolicyTest {
    private fun item(platform: Platform, url: String) = SearchItem("id", platform, "title", "author", "summary", url)

    @Test fun zhihuRoutesRemainPhoneSizedAndStrictlyValidated() {
        val answer = item(Platform.ZHIHU, "https://www.zhihu.com/question/123/answer/456")
        assertEquals(ReadingRef(Platform.ZHIHU, "answer", "456"), ReadingPolicy.reference(answer))
        assertTrue(ReadingPolicy.usePhoneDetail(answer, 599))
        assertFalse(ReadingPolicy.usePhoneDetail(answer, 600))
        assertFalse(ReadingPolicy.usePhoneDetail(answer, 0))
        for (width in listOf(1, 599, 600, 800)) assertTrue(ReadingPolicy.useNativeDetail(answer, width))
        assertFalse(ReadingPolicy.useNativeDetail(answer, 0))

        val article = item(Platform.ZHIHU, "https://zhuanlan.zhihu.com/p/123")
        assertEquals("article", ReadingPolicy.reference(article)?.kind)
        assertTrue(ReadingPolicy.usePhoneDetail(article, 599))
        assertFalse(ReadingPolicy.usePhoneDetail(article, 600))
        for (width in listOf(1, 599, 600, 800)) assertTrue(ReadingPolicy.useNativeDetail(article, width))

        val question = item(Platform.ZHIHU, "https://www.zhihu.com/question/123")
        assertNull(ReadingPolicy.reference(question))
        assertFalse(ReadingPolicy.useNativeDetail(question, 800))
        assertFalse(ReadingPolicy.usePhoneDetail(question, 599))
        for (url in listOf(
            "https://www.zhihu.com.evil.test/question/123/answer/456",
            "https://evil@www.zhihu.com/question/123/answer/456",
            "http://www.zhihu.com/question/123/answer/456",
            "https://www.zhihu.com:8443/question/123/answer/456",
        )) {
            val rejected = answer.copy(url = url)
            assertNull(ReadingPolicy.reference(rejected))
            assertFalse(ReadingPolicy.useNativeDetail(rejected, 800))
            assertFalse(ReadingPolicy.usePhoneDetail(rejected, 599))
        }
    }

    @Test fun xhsAlwaysUsesOfficialWebPageAtEveryWidth() {
        val id = "64f1828d000000001e000123"
        val note = item(Platform.XHS, "https://www.xiaohongshu.com/explore/$id")
        assertEquals(ReadingRef(Platform.XHS, "note", id), ReadingPolicy.reference(note))
        for (width in listOf(0, 1, 360, 599, 600, 800)) {
            assertFalse(ReadingPolicy.useNativeDetail(note, width), "XHS native routing at width $width")
            assertFalse(ReadingPolicy.usePhoneDetail(note, width), "XHS phone routing at width $width")
        }
    }
    @Test fun exactOfficialUrlAndIdentity() {
        val id = "64f1828d000000001e000123"
        assertEquals(id, ReadingPolicy.reference(item(Platform.XHS, "https://www.xiaohongshu.com/explore/$id?xsec_token=value"))?.id)
        for (url in listOf("https://www.xiaohongshu.com.evil.com/explore/$id", "https://evil@www.xiaohongshu.com/explore/$id",
                "http://www.xiaohongshu.com/explore/$id", "https://www.xiaohongshu.com:8443/explore/$id"))
            assertNull(ReadingPolicy.reference(item(Platform.XHS, url)))
    }
    @Test fun imagesStayOnPlatformCdnWithoutCredentials() {
        assertEquals("https://sns-webpic-qc.xhscdn.com/a", ReadingPolicy.image("http://sns-webpic-qc.xhscdn.com/a", Platform.XHS))
        assertEquals("https://pic1.zhimg.com/a", ReadingPolicy.image("//pic1.zhimg.com/a", Platform.ZHIHU))
        assertNull(ReadingPolicy.image("https://pic1.zhimg.com/a", Platform.XHS))
        assertNull(ReadingPolicy.image("https://evil@pic1.zhimg.com/a", Platform.ZHIHU))
        assertNull(ReadingPolicy.image("https://pic1.zhimg.com.evil.com/a", Platform.ZHIHU))
    }
}
