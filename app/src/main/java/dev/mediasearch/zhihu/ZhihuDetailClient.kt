package dev.mediasearch.zhihu

import dev.mediasearch.core.FailureKind
import dev.mediasearch.core.Platform
import dev.mediasearch.core.PlatformException
import dev.mediasearch.core.SearchItem
import dev.mediasearch.reading.ReadingBlock
import dev.mediasearch.reading.ReadingDetail
import dev.mediasearch.reading.ReadingHtmlParser
import dev.mediasearch.reading.ReadingPolicy
import org.json.JSONObject
import org.jsoup.Jsoup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/** Reads public Zhihu answer/article bodies through the existing signed adapter. */
class ZhihuDetailClient(private val adapter: ZhihuAdapter) {

    suspend fun detail(item: SearchItem): ReadingDetail {
        val reference = ReadingPolicy.reference(item)
        if (item.platform != Platform.ZHIHU || reference == null || reference.kind !in SUPPORTED_KINDS) {
            throw unsupported("这条知乎内容暂不支持在阅读器内读取")
        }
        // Search ids carry a type prefix; checking both values prevents a crafted
        // URL or mismatched local id from fetching unrelated content.
        if (item.id != "${reference.kind}:${reference.id}") {
            throw unsupported("知乎内容编号与链接不匹配")
        }

        val path = when (reference.kind) {
            "answer" -> "/api/v4/answers/${reference.id}?include=${encodedAnswerInclude()}"
            "article" -> "/api/v4/articles/${reference.id}"
            else -> throw unsupported("这条知乎内容暂不支持在阅读器内读取")
        }
        // Signing may call a WebView-backed JS bridge, so leave the request on the
        // caller's context; only CPU-bound parsing is dispatched off the UI thread.
        val root = adapter.getJson(path)
        return withContext(Dispatchers.Default) { parseDetail(item, reference.id, root) }
    }

    private fun parseDetail(item: SearchItem, requestedId: String, root: JSONObject): ReadingDetail {
        val responseId = root.valueAsId("id")
            ?: throw parseFailure("知乎详情响应缺少内容编号")
        if (responseId != requestedId) throw parseFailure("知乎详情响应内容编号不匹配")

        if (isExplicitlyDenied(root)) throw unsupported("知乎接口未提供此内容的读取权限，请在知乎官方页面查看")

        val content = root.opt("content") as? String ?: ""
        val limitedByApi = isLimited(root)
        val parsed = ReadingHtmlParser.parse(content)
        val limited = limitedByApi || parsed.limited
        if (parsed.blocks.isEmpty() && !limited) {
            // Deliberately do not fall back to SearchItem.summary: it is an excerpt,
            // not the requested answer/article body.
            throw unsupported("知乎未返回可读取的正文，请在知乎官方页面查看")
        }

        val author = root.optJSONObject("author") ?: root.optJSONObject("creator")
        val apiTitle = root.stringValue("title")
            ?: root.optJSONObject("question")?.stringValue("title")
            ?: item.title
        val apiAuthor = author?.let { it.stringValue("name") ?: it.stringValue("nickname") }
            ?: item.author
        val avatar = author?.let { it.stringValue("avatar_url") ?: it.stringValue("face") }
            ?.let { ReadingPolicy.image(it, Platform.ZHIHU) }
        val authorDescription = author?.let { it.stringValue("headline") ?: it.stringValue("description") }
            ?.let(::plainTextOrNull)
        val publishedAt = listOf("created_time", "created", "published_time")
            .firstNotNullOfOrNull { root.positiveLong(it) }
            ?: item.publishedAt
        val likes = root.nonNegativeLong("voteup_count")
        val detailCounts = buildMap {
            likes?.let { put("likes", it) }
            root.nonNegativeLong("comment_count")?.let { put("comments", it) }
            root.nonNegativeLong("favorite_count")?.let { put("favorites", it) }
        }

        val notices = buildList {
            addAll(parsed.notices)
            if (limitedByApi) add(LIMITED_NOTICE)
            if (parsed.blocks.isEmpty() && limited) add("知乎已标记该内容受限，接口未提供可显示的正文。")
        }.distinct()
        val blocks = if (parsed.blocks.isEmpty() && limited) {
            listOf(ReadingBlock(type = "unsupported", text = "该知乎内容已标记为付费或截断，当前无法显示正文。"))
        } else {
            parsed.blocks
        }

        return ReadingDetail(
            item = item.copy(
                title = apiTitle,
                author = apiAuthor,
                // This is a short preview of the fetched body for saved-library rows,
                // never a substitute for detail.blocks.
                summary = bodyPreview(parsed.blocks),
                publishedAt = publishedAt,
                metric = likes?.toString().orEmpty(),
                engagement = likes,
                views = null,
                metricCounts = detailCounts,
            ),
            blocks = blocks,
            images = parsed.images,
            avatar = avatar,
            authorDescription = authorDescription,
            limited = limited,
            notice = notices.takeIf { it.isNotEmpty() }?.joinToString(" "),
        )
    }

    private fun encodedAnswerInclude(): String = URLEncoder.encode(ANSWER_INCLUDE, StandardCharsets.UTF_8.name())

    private fun isLimited(root: JSONObject): Boolean {
        val flags = listOf(
            "is_paid", "is_premium", "is_truncated", "truncated", "content_truncated",
            "is_limited", "has_more_content", "is_content_hidden",
        )
        if (flags.any { root.isTruthyFlag(it) }) return true
        val paidInfo = root.optJSONObject("paid_info") ?: return false
        return listOf("is_paid", "is_premium", "is_limited", "is_truncated")
            .any { paidInfo.isTruthyFlag(it) }
    }

    private fun isExplicitlyDenied(root: JSONObject): Boolean =
        root.hasFalseFlag("is_visible") || root.hasFalseFlag("is_public") || root.hasFalseFlag("can_read") ||
            root.isTruthyFlag("is_deleted") || root.isTruthyFlag("is_hidden")

    private fun JSONObject.isTruthyFlag(name: String): Boolean {
        if (!has(name) || isNull(name)) return false
        return when (val value = opt(name)) {
            is Boolean -> value
            is Number -> value.toInt() == 1
            is String -> value.trim().lowercase() in setOf("true", "1", "yes", "paid", "limited", "truncated")
            else -> false
        }
    }

    private fun JSONObject.hasFalseFlag(name: String): Boolean {
        if (!has(name) || isNull(name)) return false
        return when (val value = opt(name)) {
            is Boolean -> !value
            is Number -> value.toInt() == 0
            is String -> value.trim().lowercase() in setOf("false", "0", "no")
            else -> false
        }
    }

    private fun JSONObject.valueAsId(name: String): String? {
        if (!has(name) || isNull(name)) return null
        val value = opt(name) ?: return null
        val text = when (value) {
            is String, is Number -> value.toString()
            else -> return null
        }
        return text.takeIf { it.matches(ID_PATTERN) }
    }

    private fun JSONObject.stringValue(name: String): String? =
        (opt(name) as? String)?.trim()?.takeIf(String::isNotEmpty)

    private fun JSONObject.positiveLong(name: String): Long? {
        if (!has(name) || isNull(name)) return null
        val value = opt(name)
        val number = when (value) {
            is Number -> value.toLong()
            is String -> value.toLongOrNull()
            else -> null
        }
        return number?.takeIf { it > 0 }
    }

    private fun JSONObject.nonNegativeLong(name: String): Long? {
        if (!has(name) || isNull(name)) return null
        val value = opt(name)
        val number = when (value) {
            is Number -> value.toLong().takeIf { value.toDouble() == it.toDouble() }
            is String -> value.toLongOrNull()
            else -> null
        }
        return number?.takeIf { it >= 0 }
    }

    private fun bodyPreview(blocks: List<ReadingBlock>): String {
        val text = blocks.asSequence()
            .filter { it.type in setOf("paragraph", "heading", "quote", "code") }
            .map { it.text.trim() }
            .filter(String::isNotEmpty)
            .joinToString(" ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (text.length <= PREVIEW_LIMIT) return text
        var end = PREVIEW_LIMIT
        if (Character.isHighSurrogate(text[end - 1])) end--
        return text.substring(0, end)
    }

    private fun plainTextOrNull(value: String): String? =
        Jsoup.parseBodyFragment(value).text().trim().takeIf(String::isNotEmpty)

    private fun parseFailure(message: String): PlatformException = PlatformException(FailureKind.PARSE, message)
    private fun unsupported(message: String): PlatformException = PlatformException(FailureKind.UNSUPPORTED, message)

    private companion object {
        val SUPPORTED_KINDS = setOf("answer", "article")
        val ID_PATTERN = Regex("[0-9]+")
        const val PREVIEW_LIMIT = 360
        const val ANSWER_INCLUDE =
            "content,created_time,updated_time,voteup_count,comment_count,favorite_count," +
                "question{id,title},author{id,name,headline,description,avatar_url}"
        const val LIMITED_NOTICE = "知乎详情标记了付费或截断状态，当前只显示接口返回的可访问内容。"
    }
}
