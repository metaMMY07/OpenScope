package dev.mediasearch.xhs

import dev.mediasearch.core.FailureKind
import dev.mediasearch.core.Platform
import dev.mediasearch.core.PlatformException
import dev.mediasearch.core.SearchItem
import org.json.JSONArray
import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class XhsNoteParserTest {
    private val id = "64a1b2c3d4e5f67890123456"
    private val item get() = SearchItem(id, Platform.XHS, "搜索标题", "搜索作者", "搜索摘要",
        "https://www.xiaohongshu.com/explore/$id", "https://sns-img-qc.xhscdn.com/search-cover")

    @Test fun parsesFullNoteCountsMillisecondsAndPreservesParagraphTextAndImageOrder() {
        val data = payload().apply {
            put("title", "详情标题")
            put("description", "第一行\n第二行\n\n新段落")
            put("publishedAt", 1_730_000_000_000L)
            put("stats", JSONObject().put("likes", "1.2万").put("favorites", "3")
                .put("comments", JSONObject.NULL).put("shares", ""))
            put("images", JSONArray()
                .put(image("https://sns-img-qc.xhscdn.com/photo-b?imageView2%2F2%2Fw%2F1080", 800, 600))
                .put(image("https://sns-img-qc.xhscdn.com/photo-a", 1200, 900)))
        }

        val result = XhsNoteParser.parse(data, item)

        assertEquals("详情标题", result.item.title)
        assertEquals(listOf("第一行\n", "第二行\n", "\n", "新段落"), result.blocks.map { it.text })
        assertEquals("第一行\n第二行\n\n新段落", result.blocks.joinToString("") { it.text })
        assertEquals(1_730_000_000L, result.item.publishedAt)
        assertEquals(mapOf("likes" to 12_000L, "favorites" to 3L), result.item.metricCounts)
        assertEquals(listOf("https://sns-img-qc.xhscdn.com/photo-b?imageView2%2F2%2Fw%2F1080", "https://sns-img-qc.xhscdn.com/photo-a"),
            result.images.map { it.url })
        assertEquals(listOf(800, 1200), result.images.map { it.width })
    }

    @Test fun pureImageNoteUsesExplicitGenericLabelAndRejectsNonCdnImages() {
        val data = payload().apply {
            put("images", JSONArray()
                .put(image("https://sns-img-qc.xhscdn.com/first", 900, 700))
                .put(image("https://xhscdn.com.attacker.test/evil", 900, 700))
                .put(image("https://images.example.test/evil", 900, 700)))
        }

        val result = XhsNoteParser.parse(data, item)

        assertEquals("图文笔记", result.item.title)
        assertTrue(result.blocks.isEmpty())
        assertEquals(listOf("https://sns-img-qc.xhscdn.com/first"), result.images.map { it.url })
        assertEquals("", result.item.summary)
    }

    @Test fun missingTextAndMediaFailsInsteadOfUsingSearchSummary() {
        val data = payload()
        val error = assertFailsWithPlatformParse { XhsNoteParser.parse(data, item) }
        assertEquals(FailureKind.PARSE, error.kind)
        assertEquals("搜索摘要", item.summary)
    }

    @Test fun descriptionCanSupplyOnlyTheVisibleTitleAndUnknownStatsStayAbsent() {
        val data = payload().put("description", "正文第一行\n正文第二行")
            .put("stats", JSONObject().put("likes", JSONObject.NULL).put("comments", "未知"))

        val result = XhsNoteParser.parse(data, item)

        assertEquals("正文第一行", result.item.title)
        assertEquals(emptyMap(), result.item.metricCounts)
        assertEquals("正文第一行\n正文第二行", result.item.summary)
    }

    @Test fun longDescriptionIsCompleteInBoundedBlocksAndLibraryPreviewIsCapped() {
        val description = ("段落😀内容。".repeat(500) + "\n下一行。".repeat(350))
        val result = XhsNoteParser.parse(payload().put("description", description), item)

        assertTrue(result.blocks.size > 1)
        assertTrue(result.blocks.all { it.text.length <= 1800 })
        assertEquals(description, result.blocks.joinToString("") { it.text })
        assertTrue(result.item.summary.length <= 1000)
        assertEquals(description.take(result.item.summary.length), result.item.summary)
    }

    @Test fun videoWithoutTextRemainsClearlyDegradedAndHasNoPlayableUrl() {
        val data = payload().put("kind", "video").put("notice", "小红书官方播放入口")
            .put("videoUrl", "https://sns-video-qc.xhscdn.com/private-signature")

        val result = XhsNoteParser.parse(data, item)

        assertEquals("视频笔记", result.item.title)
        assertTrue(result.blocks.isEmpty())
        assertTrue(result.notice!!.contains("官方播放入口"))
        assertFalse(result.toMap().toString().contains("private-signature"))
    }

    @Test fun mismatchedIdsAndAttackerItemUrlsAreRejected() {
        val wrongId = payload().put("id", "64a1b2c3d4e5f67890123457")
            .put("description", "正文")
        assertEquals(FailureKind.PARSE, assertFailsWithPlatformParse { XhsNoteParser.parse(wrongId, item) }.kind)

        val attacker = item.copy(url = "https://www.xiaohongshu.com.attacker.test/explore/$id")
        assertEquals(FailureKind.PARSE, assertFailsWithPlatformParse { XhsNoteParser.parse(payload(), attacker) }.kind)
    }

    @Test fun loginAndChallengeFlagsRemainObservableAsTypedFailures() {
        val loginError = assertFailsWithPlatformParse {
            XhsNoteParser.parse(payload().put("loginVisible", true), item)
        }
        assertEquals(FailureKind.LOGIN_REQUIRED, loginError.kind)
        val challengeError = assertFailsWithPlatformParse {
            XhsNoteParser.parse(payload().put("challenge", true), item)
        }
        assertEquals(FailureKind.CHALLENGE, challengeError.kind)
    }

    private fun payload() = JSONObject().put("id", id).put("title", "").put("description", "")
        .put("author", "").put("avatar", "").put("stats", JSONObject())
        .put("images", JSONArray()).put("kind", "normal").put("challenge", false)
        .put("loginVisible", false).put("complete", true).put("limited", false)

    private fun image(url: String, width: Int, height: Int) = JSONObject()
        .put("url", url).put("width", width).put("height", height)

    private fun assertFailsWithPlatformParse(block: () -> Any?): PlatformException = try {
        block()
        throw AssertionError("Expected PlatformException")
    } catch (error: PlatformException) {
        error
    }
}
