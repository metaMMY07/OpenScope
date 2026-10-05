package dev.mediasearch.xhs

import dev.mediasearch.core.FailureKind
import dev.mediasearch.core.Platform
import dev.mediasearch.core.PlatformException
import dev.mediasearch.core.SearchItem
import dev.mediasearch.core.displayCount
import dev.mediasearch.reading.ReadingBlock
import dev.mediasearch.reading.ReadingDetail
import dev.mediasearch.reading.ReadingImage
import dev.mediasearch.reading.ReadingPolicy
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

/** Parses the bounded, current-note payload emitted by xhs-note-detail.js. */
object XhsNoteParser {
    private val noteIdPattern = Regex("^[a-fA-F0-9]{24}$")
    private val statKeys = listOf("likes", "favorites", "comments", "shares")

    fun parse(data: JSONObject, item: SearchItem): ReadingDetail {
        val ref = ReadingPolicy.reference(item)
        if (item.platform != Platform.XHS || ref?.kind != "note" || !ref.id.equals(item.id, ignoreCase = true)) {
            throw parseError("这条小红书笔记链接无效")
        }

        val returnedId = data.optString("id", "").trim()
        if (!noteIdPattern.matches(returnedId) || !returnedId.equals(ref.id, ignoreCase = true)) {
            throw parseError("小红书返回的笔记编号与当前笔记不一致")
        }
        if (data.optBoolean("challenge")) {
            throw PlatformException(FailureKind.CHALLENGE, "小红书要求完成安全验证，请在官方页面处理后返回")
        }
        if (data.optBoolean("loginVisible")) {
            throw PlatformException(FailureKind.LOGIN_REQUIRED, "请在小红书官方页面登录后查看笔记")
        }
        if (!data.optBoolean("complete")) throw parseError("小红书笔记内容尚未加载完整")

        val description = data.optString("description", "").normalizeNoteText()
        val images = parseImages(data.optJSONArray("images"))
        val kind = data.optString("kind", "normal").lowercase().takeIf { it == "video" } ?: "normal"
        if (description.isBlank() && images.isEmpty() && kind != "video") {
            throw parseError("小红书笔记标题、正文和图片内容均未加载")
        }

        val suppliedTitle = data.optString("title", "").normalizeNoteText()
        val title = suppliedTitle.ifBlank {
            when {
                description.isNotBlank() -> description.lineSequence().firstOrNull(String::isNotBlank)?.trim().orEmpty()
                kind == "video" -> "视频笔记"
                images.isNotEmpty() -> "图文笔记"
                else -> ""
            }
        }
        if (title.isBlank()) throw parseError("小红书笔记标题无法读取")

        val stats = parseStats(data.optJSONObject("stats"))
        val rawPublishedAt = data.opt("publishedAt")
        val publishedAt = parseTimestamp(rawPublishedAt) ?: item.publishedAt
        val author = data.optString("author", "").normalizeNoteText().ifBlank { item.author }
        val avatar = cdnImage(data.optString("avatar", ""))
        val cover = images.firstOrNull()?.url ?: cdnImage(item.thumbnailUrl).orEmpty()
        val updatedItem = item.copy(
            title = title,
            author = author,
            summary = summaryPreview(description),
            thumbnailUrl = cover,
            publishedAt = publishedAt,
            engagement = stats["likes"],
            metricCounts = stats,
        )
        val blocks = descriptionBlocks(description)
        val suppliedNotice = data.optString("notice", "").normalizeNoteText().ifBlank { null }
        val notice = if (kind == "video") {
            suppliedNotice ?: "这是视频笔记，当前仅提供封面与介绍；请通过小红书官方页面观看。"
        } else suppliedNotice
        return ReadingDetail(
            item = updatedItem,
            blocks = blocks,
            images = images,
            avatar = avatar,
            limited = data.optBoolean("limited"),
            notice = notice,
        )
    }

    private fun parseImages(rows: JSONArray?): List<ReadingImage> {
        if (rows == null) return emptyList()
        return buildList {
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                val url = cdnImage(row.optString("url", "")) ?: continue
                add(ReadingImage(url, dimension(row.opt("width")), dimension(row.opt("height"))))
            }
        }
    }

    private fun parseStats(raw: JSONObject?): Map<String, Long> {
        if (raw == null) return emptyMap()
        return statKeys.mapNotNull { key -> parseCount(raw.opt(key))?.let { key to it } }.toMap()
    }

    private fun parseCount(value: Any?): Long? = when (value) {
        null, JSONObject.NULL -> null
        is Number -> value.toDouble().takeIf { it.isFinite() && it >= 0 && it < Long.MAX_VALUE.toDouble() }?.toLong()
        is String -> displayCount(value)
        else -> null
    }

    private fun parseTimestamp(value: Any?): Long? {
        val raw = when (value) {
            null, JSONObject.NULL -> return null
            is Number -> value.toDouble()
            is String -> value.trim().toDoubleOrNull() ?: return null
            else -> return null
        }
        if (!raw.isFinite() || raw <= 0 || raw >= Long.MAX_VALUE.toDouble()) return null
        val whole = raw.toLong()
        val seconds = if (whole > 1_000_000_000_000L) whole / 1000 else whole
        return seconds.takeIf { it > 0 }
    }

    private fun dimension(value: Any?): Int? {
        val raw = when (value) {
            is Number -> value.toDouble()
            is String -> value.toDoubleOrNull() ?: return null
            else -> return null
        }
        return raw.takeIf { it.isFinite() && it in 1.0..20_000.0 }?.toInt()
    }

    /** Keep real line boundaries and all text in Flutter blocks, with a bounded block size. */
    private fun descriptionBlocks(text: String): List<ReadingBlock> {
        if (text.isBlank()) return emptyList()
        val result = ArrayList<ReadingBlock>()
        var lineStart = 0
        while (lineStart < text.length) {
            val newline = text.indexOf('\n', lineStart)
            val lineEnd = if (newline >= 0) newline + 1 else text.length
            var chunkStart = lineStart
            while (chunkStart < lineEnd) {
                var chunkEnd = minOf(chunkStart + 1800, lineEnd)
                if (chunkEnd < lineEnd && Character.isHighSurrogate(text[chunkEnd - 1]) &&
                    Character.isLowSurrogate(text[chunkEnd])) chunkEnd--
                result += ReadingBlock("paragraph", text = text.substring(chunkStart, chunkEnd))
                chunkStart = chunkEnd
            }
            lineStart = lineEnd
        }
        return result
    }

    /** The library preview stays compact; the full article remains in [ReadingDetail.blocks]. */
    private fun summaryPreview(text: String): String {
        if (text.length <= 1000) return text
        val end = if (Character.isHighSurrogate(text[999]) && Character.isLowSurrogate(text[1000])) 999 else 1000
        return text.substring(0, end)
    }

    /** XHS media and avatar images are accepted only from the official CDN host family. */
    private fun cdnImage(raw: String?): String? = runCatching {
        var value = raw?.trim().orEmpty()
        if (value.startsWith("//")) value = "https:$value"
        val uri = URI(value)
        val host = uri.host?.lowercase() ?: return null
        if (uri.scheme != "https" || uri.userInfo != null || uri.port !in setOf(-1, 443) ||
            !(host == "xhscdn.com" || host.endsWith(".xhscdn.com"))) return null
        val query = uri.rawQuery?.let { "?$it" }.orEmpty()
        URI("https://$host${uri.rawPath.orEmpty()}$query").toASCIIString()
    }.getOrNull()

    private fun String.normalizeNoteText(): String = replace("\r\n", "\n").replace('\r', '\n').trim()

    private fun parseError(message: String) = PlatformException(FailureKind.PARSE, message)
}
