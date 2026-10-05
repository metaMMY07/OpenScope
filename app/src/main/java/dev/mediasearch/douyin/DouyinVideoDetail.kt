package dev.mediasearch.douyin

import dev.mediasearch.core.*
import org.json.JSONObject

/** Signed media addresses are host-owned and never included in the Flutter DTO. */
data class DouyinVideoDetail(
    val item: SearchItem,
    val durationMs: Long?, val width: Int?, val height: Int?,
    val avatar: String?, val authorDescription: String,
    val media: List<String>, val notice: String?,
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "schemaVersion" to 1, "id" to item.id, "title" to item.title, "description" to item.summary,
        "cover" to item.thumbnailUrl, "publishedAt" to item.publishedAt,
        "durationMs" to durationMs, "width" to width, "height" to height,
        "presentation" to DouyinVideoPolicy.presentation(durationMs, width, height),
        "author" to mapOf("name" to item.author, "avatar" to avatar, "description" to authorDescription),
        "stats" to (item.metricCounts + item.views?.let { mapOf("views" to it) }.orEmpty()), "notice" to notice,
    )
}

object DouyinVideoParser {
    fun parse(data: JSONObject, expected: SearchItem): DouyinVideoDetail {
        if (!DouyinVideoPolicy.useNativeDetail(expected) || data.optString("id") != expected.id)
            throw PlatformException(FailureKind.PARSE, "视频编号与当前内容不一致")
        if (data.optBoolean("challenge")) throw PlatformException(FailureKind.CHALLENGE, "请在抖音官方页完成验证，再返回重试")
        if (data.optBoolean("loginVisible")) throw PlatformException(FailureKind.LOGIN_REQUIRED, "请在抖音官方页登录，再返回重试")
        if (!data.optBoolean("complete")) throw PlatformException(FailureKind.PARSE, "视频详情尚未加载完整")
        if (data.optString("kind") == "image") throw PlatformException(FailureKind.UNSUPPORTED, "图集请在抖音官方页查看")
        val description = text(data, "description").trim().take(50_000)
        val title = text(data, "title").trim().ifBlank { description.take(200) }
        if (title.isBlank()) throw PlatformException(FailureKind.PARSE, "视频介绍未能读取")
        val author = data.optJSONObject("author") ?: JSONObject()
        val rawStats = data.optJSONObject("stats") ?: JSONObject()
        val stats = listOf("likes", "favorites", "comments", "shares", "views").mapNotNull { key ->
            number(rawStats.opt(key))?.let { key to it }
        }.toMap()
        val timestamp = number(data.opt("publishedAt"))?.takeIf { it > 0 }?.let { if (it >= 1_000_000_000_000) it / 1000 else it }
        val item = expected.copy(title = title, author = text(author, "name"), summary = description,
            thumbnailUrl = DouyinVideoPolicy.image(text(data, "cover")).orEmpty(), publishedAt = timestamp,
            // Library schema stores views in its own column, separate from the
            // allowlisted interaction counters. Douyin detail may mask it as 0.
            metricCounts = stats.filterKeys { it != "views" }, engagement = stats["likes"],
            views = stats["views"]?.takeIf { it > 0 })
        val rawMedia = data.optJSONArray("media")
        val media = (0 until minOf(rawMedia?.length() ?: 0, 4)).mapNotNull { index ->
            DouyinVideoPolicy.media(rawMedia!!.optString(index))
        }.distinct()
        val notice = text(data, "notice").trim().takeIf { it.isNotBlank() }
            ?: if (media.isEmpty()) "未取得可播放地址，请在官方页继续观看" else null
        return DouyinVideoDetail(item, number(data.opt("durationMs"))?.takeIf { it > 0 },
            dimension(data.opt("width")), dimension(data.opt("height")),
            DouyinVideoPolicy.image(text(author, "avatar")), text(author, "description").take(1000), media, notice)
    }

    private fun text(data: JSONObject, key: String) = (data.opt(key) as? String).orEmpty()

    private fun number(value: Any?): Long? = when (value) {
        is Number -> value.toDouble().takeIf { it.isFinite() && it >= 0 && it < Long.MAX_VALUE.toDouble() }?.toLong()
        is String -> displayCount(value)
        else -> null
    }
    private fun dimension(value: Any?): Int? = number(value)?.takeIf { it in 1..16384 }?.toInt()
}
