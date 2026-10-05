package dev.mediasearch.bilibili

import dev.mediasearch.core.Platform
import dev.mediasearch.core.SearchItem
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BilibiliPhonePolicyTest {
    private val video = SearchItem("BV1abcde1234", Platform.BILIBILI, "视频", "", "",
        "https://www.bilibili.com/video/BV1abcde1234")

    @Test fun `phone policy stays phone sized while native detail extends to tablets`() {
        assertTrue(BilibiliPhonePolicy.usePhoneDetail(video, 360))
        assertTrue(BilibiliPhonePolicy.usePhoneDetail(video, 599))
        assertFalse(BilibiliPhonePolicy.usePhoneDetail(video, 600))
        assertFalse(BilibiliPhonePolicy.usePhoneDetail(video, 800))
        assertFalse(BilibiliPhonePolicy.usePhoneDetail(video, 0))
        assertTrue(BilibiliPhonePolicy.useNativeDetail(video, 1))
        assertTrue(BilibiliPhonePolicy.useNativeDetail(video, 599))
        assertTrue(BilibiliPhonePolicy.useNativeDetail(video, 600))
        assertTrue(BilibiliPhonePolicy.useNativeDetail(video, 800))
        assertFalse(BilibiliPhonePolicy.useNativeDetail(video, 0))
        assertFalse(BilibiliPhonePolicy.usePhoneDetail(video.copy(platform = Platform.XHS), 360))
        assertFalse(BilibiliPhonePolicy.usePhoneDetail(video.copy(url = "https://space.bilibili.com/1"), 360))
        assertFalse(BilibiliPhonePolicy.useNativeDetail(video.copy(platform = Platform.XHS), 800))
        assertFalse(BilibiliPhonePolicy.useNativeDetail(video.copy(url = "https://space.bilibili.com/1"), 800))
    }

    @Test fun `video route rejects lookalike hosts cleartext and credential urls`() {
        for (url in listOf(
            "https://bilibili.com.evil.test/video/BV1abcde1234",
            "http://www.bilibili.com/video/BV1abcde1234",
            "https://user@www.bilibili.com/video/BV1abcde1234",
            "https://www.bilibili.com:8443/video/BV1abcde1234",
        )) {
            assertNull(BilibiliPhonePolicy.videoId(url))
            assertFalse(BilibiliPhonePolicy.useNativeDetail(video.copy(url = url), 800))
        }
    }

    @Test fun `streaming accepts only secure bilibili cdn destinations`() {
        assertTrue(BilibiliPhonePolicy.allowedMedia("https://upos-sz-mirrorcos.bilivideo.com/video.mp4?expires=123"))
        assertFalse(BilibiliPhonePolicy.allowedMedia("http://upos-sz-mirrorcos.bilivideo.com/video.mp4"))
        assertFalse(BilibiliPhonePolicy.allowedMedia("https://bilivideo.com.evil.test/video.mp4"))
        assertFalse(BilibiliPhonePolicy.allowedMedia("https://www.bilibili.com/video.mp4"))
    }
}
