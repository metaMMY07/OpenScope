package dev.mediasearch.zhihu

import dev.mediasearch.core.FailureKind
import dev.mediasearch.core.HttpResponse
import dev.mediasearch.core.HttpTransport
import dev.mediasearch.core.Platform
import dev.mediasearch.core.PlatformException
import dev.mediasearch.core.SearchItem
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.json.JSONObject

class ZhihuCommentsClientTest {

    @Test
    fun answerArticleAndChildUseTheirOwnCommentRoutes() = runTest {
        val requests = mutableListOf<String>()
        val client = client({
            requests += it
            HttpResponse(200, "{\"data\":[],\"paging\":{\"is_end\":true}}")
        })

        client.comments(answerItem(), cursor = "next page")
        client.comments(articleItem())
        client.comments(answerItem(), parentId = "321")

        assertEquals(3, requests.size)
        assertTrue(requests[0].startsWith("https://www.zhihu.com/api/v4/comment_v5/answers/42/root_comment?"))
        assertTrue(requests[0].contains("offset=next+page&limit=10"))
        assertTrue(requests[1].startsWith("https://www.zhihu.com/api/v4/comment_v5/articles/99/root_comment?"))
        assertTrue(requests[2].startsWith("https://www.zhihu.com/api/v4/comment_v5/comment/321/child_comment?"))
    }

    @Test
    fun parsesNestedAndDirectAuthorsCleansHtmlAndKeepsMissingCountsUnknown() = runTest {
        val body = """
            {
              "data": [
                {
                  "type":"comment", "id":"900",
                  "content":"<p>Hello <b>world</b><script>private()</script><style>.x{}</style><iframe>frame</iframe></p>",
                  "author":{"member":{"name":"Alice","avatar_url":"https://pic.zhimg.com/a.jpg"}},
                  "reply_to_author":{"member":{"name":"Bob"}}, "created_time":1700000000
                },
                {"type":"comment", "id":"901", "content":"<p>Direct author</p>", "author":{"name":"Carol"}, "like_count":3, "child_comment_count":2}
              ],
              "paging":{"is_end":true,"next":"https://www.zhihu.com/ignored"}
            }
        """.trimIndent()
        val result = client { HttpResponse(200, body) }.comments(answerItem())
        val items = result["items"] as List<Map<String, Any?>>

        assertEquals(2, items.size)
        assertEquals("Hello world", items[0]["content"])
        assertEquals("Alice", items[0]["author"])
        assertEquals("https://pic.zhimg.com/a.jpg", items[0]["avatar"])
        assertEquals("Bob", items[0]["replyTo"])
        assertEquals(1_700_000_000L, items[0]["publishedAt"])
        assertNull(items[0]["likes"])
        assertNull(items[0]["replyCount"])
        assertEquals("Carol", items[1]["author"])
        assertEquals(3L, items[1]["likes"])
        assertEquals(2L, items[1]["replyCount"])
        assertEquals("", result["cursor"])
        assertFalse(result["hasMore"] as Boolean)
    }

    @Test
    fun nextCursorComesFromAnAllowedNextUrlOffsetAndStopsAtEnd() = runTest {
        val answerPath = "/api/v4/comment_v5/answers/42/root_comment"
        var body = page(next = "https://www.zhihu.com$answerPath?offset=opaque-token&limit=10")
        val requests = mutableListOf<String>()
        val reader = client({
            requests += it
            HttpResponse(200, body)
        })

        val first = reader.comments(answerItem())
        assertEquals("opaque-token", first["cursor"])
        assertTrue(first["hasMore"] as Boolean)

        body = page(isEnd = true, next = "https://www.zhihu.com$answerPath?offset=must-not-be-used")
        val last = reader.comments(answerItem(), cursor = first["cursor"] as String)
        assertTrue(requests[1].contains("offset=opaque-token&limit=10"))
        assertEquals("", last["cursor"])
        assertFalse(last["hasMore"] as Boolean)
    }

    @Test
    fun hostileNextHostCannotSupplyCursor() = runTest {
        val path = "/api/v4/comment_v5/answers/42/root_comment"
        val result = client {
            HttpResponse(200, page(next = "https://evil.example$path?offset=attacker-value"))
        }.comments(answerItem())

        assertEquals("", result["cursor"])
        assertFalse(result["hasMore"] as Boolean)
    }

    @Test
    fun mismatchedItemHostCursorAndParentAreRejectedBeforeNetwork() = runTest {
        var called = false
        val reader = client {
            called = true
            HttpResponse(200, "{\"data\":[]}")
        }
        val invalidItems = listOf(
            answerItem().copy(id = "article:42"),
            answerItem().copy(url = "https://attacker.example/question/7/answer/42"),
        )
        for (item in invalidItems) {
            assertEquals(FailureKind.UNSUPPORTED, assertFailsWith<PlatformException> {
                reader.comments(item)
            }.kind)
        }
        assertEquals(FailureKind.UNSUPPORTED, assertFailsWith<PlatformException> {
            reader.comments(answerItem(), cursor = "bad\ncursor")
        }.kind)
        assertEquals(FailureKind.UNSUPPORTED, assertFailsWith<PlatformException> {
            reader.comments(answerItem(), parentId = "not-a-comment-id")
        }.kind)
        assertFalse(called)
    }

    @Test
    fun unauthorizedSessionRemainsLoginRequired() = runTest {
        val error = assertFailsWith<PlatformException> {
            client { HttpResponse(401, "{}") }.comments(answerItem())
        }
        assertEquals(FailureKind.LOGIN_REQUIRED, error.kind)
    }

    private fun client(response: (String) -> HttpResponse): ZhihuCommentsClient =
        ZhihuCommentsClient(
            ZhihuAdapter(
                transport = object : HttpTransport {
                    override suspend fun get(url: String, headers: Map<String, String>): HttpResponse = response(url)
                },
                cookieProvider = { "d_c0=d; z_c0=z" },
                evaluate = { expression ->
                    when {
                        expression.startsWith("get_sign_input(") -> JSONObject.quote("test")
                        expression == "get_zst_81()" -> JSONObject.quote("zst")
                        expression.startsWith("finish(") -> JSONObject.quote("zse")
                        else -> error("unexpected expression: $expression")
                    }
                },
            ),
        )

    private fun page(isEnd: Boolean = false, next: String): String = JSONObject()
        .put("data", org.json.JSONArray().put(JSONObject().put("id", "1").put("content", "分页评论")))
        .put("paging", JSONObject().put("is_end", isEnd).put("next", next))
        .toString()

    private fun answerItem(): SearchItem = SearchItem(
        id = "answer:42",
        platform = Platform.ZHIHU,
        title = "Question",
        author = "Alice",
        summary = "",
        url = "https://www.zhihu.com/question/7/answer/42",
    )

    private fun articleItem(): SearchItem = SearchItem(
        id = "article:99",
        platform = Platform.ZHIHU,
        title = "Article",
        author = "Bob",
        summary = "",
        url = "https://zhuanlan.zhihu.com/p/99",
    )
}
