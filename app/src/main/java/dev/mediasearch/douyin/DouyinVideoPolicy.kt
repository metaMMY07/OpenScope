package dev.mediasearch.douyin

import dev.mediasearch.core.Platform
import dev.mediasearch.core.SearchItem
import java.net.URI

/** Only ordinary video detail routes are replaced, on both phones and tablets. */
object DouyinVideoPolicy {
    fun useNativeDetail(item: SearchItem): Boolean = item.platform == Platform.DOUYIN && videoId(item.url) == item.id

    fun videoId(url: String): String? = runCatching {
        val uri = URI(url)
        if (uri.scheme != "https" || uri.userInfo != null || uri.port !in setOf(-1, 443) ||
            uri.host !in setOf("douyin.com", "www.douyin.com")) return null
        Regex("^/video/([0-9]{8,30})/?$").matchEntire(uri.path)?.groupValues?.get(1)
    }.getOrNull()

    fun media(url: String): String? = safeUrl(url, listOf("douyinvod.com", "douyin.com", "bytecdn.cn", "amemv.com", "ibytedtos.com", "snssdk.com"))
    fun image(url: String?): String? = safeUrl(url.orEmpty(), listOf("douyinpic.com", "byteimg.com", "douyinstatic.com", "douyinvod.com", "douyin.com", "ibytedtos.com", "bytecdn.cn"))

    private fun safeUrl(raw: String, roots: List<String>): String? = runCatching {
        val uri = URI(raw.trim())
        val host = uri.host?.lowercase() ?: return null
        if (uri.scheme != "https" || uri.userInfo != null || uri.port !in setOf(-1, 443) ||
            roots.none { host == it || host.endsWith(".$it") }) return null
        uri.toString()
    }.getOrNull()

    /** A viewing default, not a claim about the platform's content taxonomy. */
    fun presentation(durationMs: Long?, width: Int?, height: Int?): String =
        if ((durationMs ?: 0) >= 180_000 || (width != null && height != null && width > height * 1.15) ||
            (durationMs == null && (width == null || height == null))) "long" else "short"
}
