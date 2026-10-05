package dev.mediasearch.bilibili

import dev.mediasearch.core.Platform
import dev.mediasearch.core.SearchItem
import java.net.URI

/** Device size, not the current rotation, decides which device classes can use native detail. */
object BilibiliPhonePolicy {
    fun usePhoneDetail(item: SearchItem, smallestWidthDp: Int): Boolean =
        item.platform == Platform.BILIBILI && smallestWidthDp in 1..599 && videoId(item.url) != null

    fun useNativeDetail(item: SearchItem, smallestWidthDp: Int): Boolean =
        item.platform == Platform.BILIBILI && smallestWidthDp > 0 && videoId(item.url) != null

    fun videoId(url: String): String? = runCatching {
        val uri = URI(url)
        if (uri.scheme != "https" || uri.userInfo != null || uri.port !in listOf(-1, 443) ||
            uri.host !in setOf("www.bilibili.com", "bilibili.com", "m.bilibili.com")) return null
        val match = Regex("^/video/(BV[0-9A-Za-z]{10}|av[1-9][0-9]*)/?$").matchEntire(uri.path) ?: return null
        match.groupValues[1]
    }.getOrNull()

    /** Signed media URLs are transient. Never forward account Cookies to this network stack. */
    fun allowedMedia(url: String): Boolean = runCatching {
        val uri = URI(url)
        val host = uri.host?.lowercase() ?: return false
        uri.scheme == "https" && uri.userInfo == null && uri.port in listOf(-1, 443) &&
            listOf("bilivideo.com", "bilivideo.cn", "bilivideo.net").any { host.endsWith(".$it") }
    }.getOrDefault(false)
}
