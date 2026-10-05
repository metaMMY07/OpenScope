package dev.mediasearch.reading

import dev.mediasearch.core.Platform
import dev.mediasearch.core.SearchItem
import java.net.URI

/** Public, read-only content. Cookies and platform signing stay in the host. */
data class ReadingBlock(val type: String, val text: String = "", val url: String? = null, val level: Int = 0) {
    fun toMap(): Map<String, Any?> = mapOf("type" to type, "text" to text, "url" to url, "level" to level)
}

data class ReadingImage(val url: String, val width: Int? = null, val height: Int? = null) {
    fun toMap(): Map<String, Any?> = mapOf("url" to url, "width" to width, "height" to height)
}

data class ReadingRef(val platform: Platform, val kind: String, val id: String)

data class ReadingDetail(
    val item: SearchItem,
    val blocks: List<ReadingBlock>,
    val images: List<ReadingImage> = emptyList(),
    val avatar: String? = null,
    val authorDescription: String? = null,
    val limited: Boolean = false,
    val notice: String? = null,
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "schemaVersion" to 1, "platform" to item.platform.name, "id" to item.id,
        "title" to item.title, "author" to item.author, "avatar" to avatar,
        "authorDescription" to authorDescription, "publishedAt" to item.publishedAt,
        "stats" to item.metricCounts, "blocks" to blocks.map { it.toMap() },
        "images" to images.map { it.toMap() }, "limited" to limited, "notice" to notice,
    )
}

object ReadingPolicy {
    fun usePhoneDetail(item: SearchItem, smallestWidthDp: Int): Boolean =
        smallestWidthDp in 1..599 && reference(item)?.platform == Platform.ZHIHU

    fun useNativeDetail(item: SearchItem, smallestWidthDp: Int): Boolean =
        smallestWidthDp > 0 && reference(item)?.platform == Platform.ZHIHU

    fun reference(item: SearchItem): ReadingRef? = runCatching {
        val uri = URI(item.url)
        if (uri.scheme != "https" || uri.userInfo != null || uri.port !in setOf(-1, 443)) return null
        val path = uri.path.orEmpty()
        when (item.platform) {
            Platform.XHS -> if (uri.host == "www.xiaohongshu.com" || uri.host == "xiaohongshu.com") {
                Regex("^/(?:explore|search_result|discovery/item)/([a-fA-F0-9]{24})/?$").matchEntire(path)
                    ?.groupValues?.get(1)?.let { ReadingRef(item.platform, "note", it.lowercase()) }
            } else null
            Platform.ZHIHU -> when (uri.host) {
                "www.zhihu.com", "zhihu.com" -> Regex("^/(?:question/[0-9]+/)?answer/([0-9]+)/?$")
                    .matchEntire(path)?.groupValues?.get(1)?.let { ReadingRef(item.platform, "answer", it) }
                "zhuanlan.zhihu.com" -> Regex("^/p/([0-9]+)/?$").matchEntire(path)
                    ?.groupValues?.get(1)?.let { ReadingRef(item.platform, "article", it) }
                else -> null
            }
            else -> null
        }
    }.getOrNull()

    fun image(raw: String?, platform: Platform): String? = runCatching {
        var value = raw?.trim().orEmpty()
        if (value.startsWith("//")) value = "https:$value"
        var uri = URI(value)
        val host = uri.host?.lowercase() ?: return null
        val roots = when (platform) {
            Platform.XHS -> listOf("xhscdn.com", "xiaohongshu.com")
            Platform.ZHIHU -> listOf("zhimg.com", "zhihu.com")
            else -> return null
        }
        if (uri.userInfo != null || roots.none { host == it || host.endsWith(".$it") }) return null
        if (uri.scheme == "http" && uri.port in setOf(-1, 80)) {
            uri = URI("https://$host${uri.rawPath.orEmpty()}${uri.rawQuery?.let { "?$it" }.orEmpty()}")
        }
        if (uri.scheme != "https" || uri.port !in setOf(-1, 443)) return null
        uri.toString()
    }.getOrNull()
}
