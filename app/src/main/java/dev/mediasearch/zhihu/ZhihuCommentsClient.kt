package dev.mediasearch.zhihu

import dev.mediasearch.core.*
import dev.mediasearch.reading.ReadingPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

/** On-demand, read-only comments. Only opaque pagination offsets cross the Flutter bridge. */
class ZhihuCommentsClient(private val adapter: ZhihuAdapter) {
    suspend fun comments(item: SearchItem, cursor: String = "", parentId: String? = null): Map<String, Any?> {
        val ref = ReadingPolicy.reference(item)
        if (item.platform != Platform.ZHIHU || ref == null || ref.kind !in setOf("answer", "article") ||
            item.id != "${ref.kind}:${ref.id}") throw unsupported("知乎评论内容编号无效")
        if (cursor.length > 256 || cursor.any { it.isISOControl() }) throw unsupported("评论分页参数无效")
        if (parentId != null && !parentId.matches(Regex("[0-9]{1,24}"))) throw unsupported("评论编号无效")
        val path = if (parentId == null) "/api/v4/comment_v5/${ref.kind}s/${ref.id}/root_comment"
            else "/api/v4/comment_v5/comment/$parentId/child_comment"
        val root = adapter.getJson("$path?order=score&offset=${URLEncoder.encode(cursor, "UTF-8")}&limit=10")
        return withContext(Dispatchers.Default) { parse(root, path, cursor) }
    }

    private fun parse(root: JSONObject, path: String, cursor: String): Map<String, Any?> {
        val array = root.optJSONArray("data") ?: throw PlatformException(FailureKind.PARSE, "知乎评论列表格式错误")
        val items = buildList {
            for (i in 0 until minOf(array.length(), 30)) {
                val value = array.optJSONObject(i) ?: continue
                if (value.optString("type", "comment") != "comment") continue
                val id = value.opt("id")?.toString()?.takeIf { it.matches(Regex("[0-9]{1,24}")) } ?: continue
                val authorObject = value.optJSONObject("author")
                val author = authorObject?.optJSONObject("member") ?: authorObject
                val doc = Jsoup.parseBodyFragment(value.optString("content", ""))
                doc.select("script,style,iframe").remove()
                val content = doc.text().trim().take(12_000)
                if (content.isBlank()) continue
                val reply = value.optJSONObject("reply_to_author")?.let { it.optJSONObject("member") ?: it }
                add(mapOf("id" to id, "content" to content,
                    "author" to author?.optString("name", "")?.takeIf { it.isNotBlank() },
                    "avatar" to author?.optString("avatar_url")?.let { ReadingPolicy.image(it, Platform.ZHIHU) },
                    "replyTo" to reply?.optString("name")?.takeIf { it.isNotBlank() },
                    "publishedAt" to number(value, "created_time"), "likes" to number(value, "like_count"),
                    "replyCount" to number(value, "child_comment_count")))
            }
        }
        val paging = root.optJSONObject("paging")
        val next = if (paging?.optBoolean("is_end", true) == false) offset(paging.optString("next"), path) else null
        return mapOf("items" to items, "cursor" to next?.takeIf { it != cursor }.orEmpty(),
            "hasMore" to (items.isNotEmpty() && next != null && next != cursor))
    }

    private fun offset(value: String, path: String): String? = runCatching {
        val uri = URI(value)
        if (uri.scheme != "https" || uri.host != "www.zhihu.com" || uri.userInfo != null ||
            uri.port !in setOf(-1, 443) || uri.path != path) return@runCatching null
        uri.rawQuery.orEmpty().split('&').firstOrNull { it.substringBefore('=') == "offset" }
            ?.substringAfter('=', "")?.let { URLDecoder.decode(it, "UTF-8") }
            ?.takeIf { it.isNotBlank() && it.length <= 256 && it.none(Char::isISOControl) }
    }.getOrNull()

    private fun number(value: JSONObject, key: String): Long? = when (val raw = value.opt(key)) {
        is Number -> raw.toLong().takeIf { it >= 0 && raw.toDouble() == it.toDouble() }
        is String -> raw.toLongOrNull()?.takeIf { it >= 0 }
        else -> null
    }
    private fun unsupported(message: String) = PlatformException(FailureKind.UNSUPPORTED, message)
}
