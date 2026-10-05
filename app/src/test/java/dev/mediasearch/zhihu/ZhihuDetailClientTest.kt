package dev.mediasearch.zhihu

import dev.mediasearch.core.FailureKind
import dev.mediasearch.core.HttpResponse
import dev.mediasearch.core.HttpTransport
import dev.mediasearch.core.Platform
import dev.mediasearch.core.PlatformException
import dev.mediasearch.core.SearchItem
import dev.mediasearch.reading.ReadingHtmlParser
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.json.JSONObject

class ZhihuDetailClientTest {

    @Test
    fun answerLoadsRealBodyAndPreservesOrderedBlocksAndImages() = runTest {
        var requestedPath = ""
        val response = answerResponse(
            content = """
                <p>Intro <a href="https://example.org/read">link</a></p>
                <figure><img src="https://pic.zhimg.com/one.jpg" width="48" height="32"><figcaption><p>Caption</p></figcaption></figure>
                <p>End</p>
            """.trimIndent(),
        )
        val item = answerItem(summary = "Search excerpt must not become the body")
        val detail = client(HttpResponse(status = 200, body = response.toString(), headers = emptyMap())) { requestedPath = it }.detail(item)

        assertTrue(requestedPath.startsWith("/api/v4/answers/42?include=content%2C"))
        assertTrue(requestedPath.contains("voteup_count%2Ccomment_count%2Cfavorite_count"))
        assertTrue(requestedPath.contains("question%7Bid%2Ctitle%7D"))
        assertEquals("answer:42", detail.item.id)
        assertEquals("Question title", detail.item.title)
        assertEquals("Alice", detail.item.author)
        assertEquals("https://pic.zhimg.com/avatar.jpg", detail.avatar)
        assertEquals("Engineer", detail.authorDescription)
        assertEquals("Intro Caption End", detail.item.summary)
        assertEquals(listOf("paragraph", "link", "image", "paragraph", "paragraph"), detail.blocks.map { it.type })
        assertEquals("link", detail.blocks[1].text)
        assertEquals("https://example.org/read", detail.blocks[1].url)
        assertEquals("https://pic.zhimg.com/one.jpg", detail.images.single().url)
        assertEquals(48, detail.images.single().width)
        assertEquals(32, detail.images.single().height)
        assertEquals(detail.images.single().url, detail.blocks[2].url)
        assertEquals("Caption", detail.blocks[3].text)
        assertEquals("End", detail.blocks[4].text)
        assertTrue(detail.item.metricCounts.isEmpty())
        assertNull(detail.item.engagement)
        assertFalse(detail.limited)
    }

    @Test
    fun articleUsesPublicArticleRouteAndChecksReturnedId() = runTest {
        var requestedPath = ""
        val root = JSONObject()
            .put("id", "99")
            .put("title", "Article title")
            .put("content", "<h2>Heading</h2><p>Body</p>")
            .put("created", 1_700_000_000)
            .put("author", JSONObject().put("name", "Bob"))
        val detail = client(HttpResponse(200, root.toString())) { requestedPath = it }.detail(articleItem())

        assertEquals("/api/v4/articles/99", requestedPath)
        assertEquals("article:99", detail.item.id)
        assertEquals("Article title", detail.item.title)
        assertEquals(1_700_000_000L, detail.item.publishedAt)
        assertEquals(listOf("heading", "paragraph"), detail.blocks.map { it.type })
        assertEquals(2, detail.blocks.first().level)
    }

    @Test
    fun forgedHostAndMismatchedTypedIdAreRejectedBeforeNetwork() = runTest {
        var called = false
        val reader = client(HttpResponse(200, "{}")) { called = true }
        val attacker = answerItem().copy(url = "https://attacker.example/question/1/answer/42")
        assertEquals(FailureKind.UNSUPPORTED, assertFailsWith<PlatformException> { reader.detail(attacker) }.kind)
        val forgedId = answerItem().copy(id = "article:42")
        assertEquals(FailureKind.UNSUPPORTED, assertFailsWith<PlatformException> { reader.detail(forgedId) }.kind)
        assertFalse(called)
    }

    @Test
    fun wrongResponseIdIsParseFailure() = runTest {
        val root = JSONObject().put("id", 43).put("content", "<p>Wrong item</p>")
        val error = assertFailsWith<PlatformException> {
            client(HttpResponse(200, root.toString())).detail(answerItem())
        }
        assertEquals(FailureKind.PARSE, error.kind)
    }

    @Test
    fun blankBodyDoesNotFallBackToSearchExcerpt() = runTest {
        val error = assertFailsWith<PlatformException> {
            client(HttpResponse(status = 200, body = answerResponse(content = " ").toString(), headers = emptyMap()))
                .detail(answerItem(summary = "excerpt"))
        }
        assertEquals(FailureKind.UNSUPPORTED, error.kind)
    }

    @Test
    fun detailCountsUseOnlyPresentApiValuesAndDoNotReuseSearchCounts() = runTest {
        val oldSearchItem = answerItem().copy(
            metric = "88",
            engagement = 88,
            metricCounts = mapOf("likes" to 88L, "comments" to 77L),
        )
        val noCounts = client(
            HttpResponse(status = 200, body = answerResponse("<p>Body</p>").toString(), headers = emptyMap()),
        ).detail(oldSearchItem)
        assertTrue(noCounts.item.metricCounts.isEmpty())
        assertEquals("", noCounts.item.metric)
        assertNull(noCounts.item.engagement)

        val withCounts = answerResponse("<p>Body</p>")
            .put("voteup_count", 12)
            .put("comment_count", 0)
            .put("favorite_count", 3)
        val detail = client(HttpResponse(200, withCounts.toString())).detail(oldSearchItem)
        assertEquals(mapOf("likes" to 12L, "comments" to 0L, "favorites" to 3L), detail.item.metricCounts)
        assertEquals(12L, detail.item.engagement)
        assertEquals("12", detail.item.metric)
    }

    @Test
    fun explicitPaidOrTruncatedBodyIsMarkedLimitedWithoutInventingText() = runTest {
        val root = answerResponse(content = "<p>Visible part</p>")
            .put("is_truncated", true)
        val detail = client(HttpResponse(200, root.toString())).detail(answerItem())
        assertTrue(detail.limited)
        assertTrue(detail.notice.orEmpty().contains("截断"))
        assertEquals(listOf("Visible part"), detail.blocks.map { it.text })

        val paidEmpty = answerResponse(content = "").put("is_paid", true)
        val paidDetail = client(HttpResponse(200, paidEmpty.toString())).detail(answerItem())
        assertTrue(paidDetail.limited)
        assertEquals(listOf("unsupported"), paidDetail.blocks.map { it.type })
        assertTrue(paidDetail.notice.orEmpty().contains("付费"))
    }

    @Test
    fun inertParserRejectsUntrustedImagesAndKeepsUnsupportedContentVisible() {
        val parsed = ReadingHtmlParser.parse(
            """
                <p>Before <a href="javascript:alert(1)">unsafe link</a></p>
                <img src="https://evil.example/track.jpg" alt="blocked image">
                <script>secret()</script><style>.private{display:none}</style>
                <table><tr><th>A</th><td>B</td></tr></table>
                <span class="ztext-math" data-tex="x^2">x2</span>
                <iframe title="embedded media"></iframe>
            """.trimIndent(),
        )

        assertTrue(parsed.images.isEmpty())
        assertTrue(parsed.blocks.any { it.type == "unsupported" && it.text.contains("blocked image") })
        assertTrue(parsed.blocks.any { it.type == "unsupported" && it.text.contains("A | B") })
        assertTrue(parsed.blocks.any { it.type == "unsupported" && it.text.contains("x^2") })
        assertTrue(parsed.blocks.any { it.type == "unsupported" && it.text.contains("embedded media") })
        assertTrue(parsed.blocks.none { it.text.contains("secret()") || it.text.contains("private") })
        val unsafeLink = parsed.blocks.first { it.text.contains("unsafe link") }
        assertEquals("paragraph", unsafeLink.type)
        assertNull(unsafeLink.url)
        assertTrue(parsed.notices.size >= 3)
    }

    @Test
    fun relativeLinksResolveSafelyAndLazyImagesUseAnAllowedSource() {
        val parsed = ReadingHtmlParser.parse(
            """
                <p>See <a href="/question/7">the question</a></p>
                <img src="https://evil.example/pixel.gif" data-original="//pic.zhimg.com/real.jpg">
            """.trimIndent(),
        )
        val link = parsed.blocks.first { it.type == "link" }
        assertEquals("https://www.zhihu.com/question/7", link.url)
        assertEquals("https://pic.zhimg.com/real.jpg", parsed.images.single().url)
        assertEquals(parsed.images.single().url, parsed.blocks.last().url)
    }

    @Test
    fun adapterFailuresKeepTheirClassifications() = runTest {
        val login = client(HttpResponse(401, "{}"))
        assertEquals(FailureKind.LOGIN_REQUIRED, assertFailsWith<PlatformException> { login.detail(answerItem()) }.kind)

        val challenge = client(HttpResponse(200, "<html>captcha challenge</html>"))
        assertEquals(FailureKind.CHALLENGE, assertFailsWith<PlatformException> { challenge.detail(answerItem()) }.kind)

        val offline = ZhihuAdapter(
            transport = object : HttpTransport {
                override suspend fun get(url: String, headers: Map<String, String>): HttpResponse = error("offline")
            },
            cookieProvider = { "d_c0=d; z_c0=z" },
            evaluate = ::signatureValue,
        )
        assertEquals(
            FailureKind.NETWORK,
            assertFailsWith<PlatformException> { ZhihuDetailClient(offline).detail(answerItem()) }.kind,
        )
    }

    private fun client(response: HttpResponse, requestedPath: (String) -> Unit = {}): ZhihuDetailClient =
        ZhihuDetailClient(
            ZhihuAdapter(
                transport = object : HttpTransport {
                    override suspend fun get(url: String, headers: Map<String, String>): HttpResponse {
                        requestedPath(url.removePrefix("https://www.zhihu.com"))
                        return response
                    }
                },
                cookieProvider = { "d_c0=d; z_c0=z" },
                evaluate = ::signatureValue,
            ),
        )

    private fun signatureValue(expression: String): String = when {
        expression.startsWith("get_sign_input(") -> JSONObject.quote("test")
        expression == "get_zst_81()" -> JSONObject.quote("zst")
        expression.startsWith("finish(") -> JSONObject.quote("zse")
        else -> error("unexpected expression")
    }

    private fun answerResponse(content: String): JSONObject = JSONObject()
        .put("id", 42)
        .put("type", "answer")
        .put("content", content)
        .put("question", JSONObject().put("id", 7).put("title", "Question title"))
        .put("author", JSONObject().put("name", "Alice").put("headline", "Engineer").put("avatar_url", "https://pic.zhimg.com/avatar.jpg"))

    private fun answerItem(summary: String = ""): SearchItem = SearchItem(
        id = "answer:42",
        platform = Platform.ZHIHU,
        title = "Search question title",
        author = "Search author",
        summary = summary,
        url = "https://www.zhihu.com/question/7/answer/42",
    )

    private fun articleItem(): SearchItem = SearchItem(
        id = "article:99",
        platform = Platform.ZHIHU,
        title = "Search article title",
        author = "Search author",
        summary = "excerpt",
        url = "https://zhuanlan.zhihu.com/p/99",
    )
}
