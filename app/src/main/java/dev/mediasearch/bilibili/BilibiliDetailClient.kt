package dev.mediasearch.bilibili

import dev.mediasearch.core.FailureKind
import dev.mediasearch.core.HttpResponse
import dev.mediasearch.core.HttpTransport
import dev.mediasearch.core.PlatformException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Read-only detail, related-video, comment, and single-route playback client. */
class BilibiliDetailClient(private val transport: HttpTransport) {
    private companion object {
        const val API_BASE = "https://api.bilibili.com"
        const val VIEW_PATH = "/x/web-interface/view"
        const val RELATED_PATH = "/x/web-interface/archive/related"
        const val COMMENTS_PATH = "/x/v2/reply"
        const val PLAYURL_PATH = "/x/player/playurl"
        const val PAGE_SIZE = 20

        // No Cookie value crosses this client boundary. HttpTransport may manage
        // its own platform cookie jar, but this client never reads or returns it.
        val REQUEST_HEADERS = mapOf(
            "Accept" to "application/json, text/plain, */*",
            "Referer" to "https://www.bilibili.com/"
        )
    }

    /** Fetches detail by a BV id, an av id, or a numeric aid. */
    suspend fun detail(id: String): Map<String, Any?> {
        val videoId = VideoId.parse(id)
        val root = getJson("$API_BASE$VIEW_PATH?${videoId.query}")
        val data = root.optJSONObject("data")
            ?: throw parseFailure("B站详情响应缺少数据")
        val title = data.stringOrNull("title")
        if (title.isNullOrBlank()) throw parseFailure("B站详情响应缺少标题")

        val bvid = data.stringOrNull("bvid")
        val aid = data.longOrNull("aid")
        if (bvid == null && aid == null) throw parseFailure("B站详情响应缺少视频标识")

        val owner = data.optJSONObject("owner")
        val stat = data.optJSONObject("stat")
        return linkedMapOf<String, Any?>(
            "bvid" to bvid,
            "aid" to aid,
            "cid" to data.longOrNull("cid"),
            "title" to title,
            "description" to data.stringOrNull("desc"),
            "cover" to imageUrl(data.stringOrNull("pic")),
            "duration" to data.longOrNull("duration"),
            "publishedAt" to data.longOrNull("pubdate"),
            "author" to linkedMapOf<String, Any?>(
                "id" to owner?.longOrNull("mid"),
                "name" to owner?.stringOrNull("name"),
                "avatar" to imageUrl(owner?.stringOrNull("face"))
            ),
            "stats" to statsMap(stat),
            "pages" to parsePages(data),
            "series" to parseSeries(data)
        )
    }

    /** Fetches related videos by a BV id, an av id, or a numeric aid. */
    suspend fun related(bvid: String): List<Map<String, Any?>> {
        val videoId = VideoId.parse(bvid)
        val root = getJson("$API_BASE$RELATED_PATH?${videoId.query}")
        val data = root.optJSONArray("data")
            ?: throw parseFailure("B站相关推荐响应缺少结果列表")

        return buildList<Map<String, Any?>>(data.length()) {
            for (index in 0 until data.length()) {
                val item = data.optJSONObject(index)
                    ?: throw parseFailure("B站相关推荐项格式错误")
                add(parseRelatedItem(item))
            }
        }
    }

    suspend fun comments(aid: Long, page: Int = 1): Map<String, Any?> {
        if (aid <= 0L) throw unsupported("B站视频编号无效")
        if (page < 1) throw unsupported("B站评论页码必须大于0")

        val url = "$API_BASE$COMMENTS_PATH?type=1&oid=$aid&pn=$page&ps=$PAGE_SIZE&sort=2"
        val root = getJson(url)
        val data = root.optJSONObject("data")
            ?: throw parseFailure("B站评论响应缺少数据")
        val replies: List<Map<String, Any?>> = when {
            !data.has("replies") -> throw parseFailure("B站评论响应缺少评论列表")
            data.isNull("replies") -> emptyList<Map<String, Any?>>()
            else -> {
                val array = data.optJSONArray("replies")
                    ?: throw parseFailure("B站评论列表格式错误")
                buildList<Map<String, Any?>>(array.length()) {
                    for (index in 0 until array.length()) {
                        val reply = array.optJSONObject(index)
                            ?: throw parseFailure("B站评论项格式错误")
                        add(parseComment(reply))
                    }
                }
            }
        }

        val pageInfo = data.optJSONObject("page")
        val currentPage = pageInfo?.longOrNull("num")?.takeIf { it > 0L } ?: page.toLong()
        val pageSize = pageInfo?.longOrNull("size")?.takeIf { it > 0L } ?: PAGE_SIZE.toLong()
        val totalCount = pageInfo?.longOrNull("count")
        val cursorEnd = data.optJSONObject("cursor")?.booleanOrNull("is_end")
        val hasMore = when {
            totalCount != null -> currentPage <= Long.MAX_VALUE / pageSize && currentPage * pageSize < totalCount
            cursorEnd != null -> !cursorEnd
            else -> replies.size >= PAGE_SIZE
        }

        return linkedMapOf<String, Any?>(
            "items" to replies,
            "page" to page,
            "hasMore" to hasMore
        )
    }

    /**
     * Requests fnval=0's ordinary durl route only. Dash and other alternate
     * routes are intentionally not selected when Bilibili returns no durl.
     */
    suspend fun playback(bvid: String, cid: Long, quality: Int = 64): Map<String, Any?> {
        val videoId = VideoId.parse(bvid)
        if (cid <= 0L) throw unsupported("B站分P编号无效")
        if (quality !in 1..127) throw unsupported("B站画质参数无效")
        val url = "$API_BASE$PLAYURL_PATH?${videoId.query}&cid=$cid&qn=$quality&fnval=0&fourk=0"
        val root = getJson(url)
        val data = root.optJSONObject("data")
            ?: throw parseFailure("B站播放响应缺少数据")
        val rawSegments = data.optJSONArray("durl")
            ?: throw unsupported("B站未提供单路播放地址")
        if (rawSegments.length() == 0) throw unsupported("B站未提供单路播放地址")

        val segments = buildList<Map<String, Any?>>(rawSegments.length()) {
            for (index in 0 until rawSegments.length()) {
                val segment = rawSegments.optJSONObject(index)
                    ?: throw parseFailure("B站播放分段格式错误")
                val segmentUrl = segment.stringOrNull("url")
                    ?: throw parseFailure("B站播放分段缺少地址")
                add(
                    linkedMapOf<String, Any?>(
                        // Keep the media URL verbatim so the caller can apply its
                        // CDN policy before deciding whether to hand it to a player.
                        "url" to segmentUrl,
                        "backupUrls" to parseStringArray(segment.opt("backup_url")),
                        "durationMs" to segment.longOrNull("length"),
                        "size" to segment.longOrNull("size")
                    )
                )
            }
        }

        val durationMs = data.longOrNull("timelength")
            ?: segments.mapNotNull { it["durationMs"] as? Long }
                .takeIf { it.isNotEmpty() }
                ?.sum()

        return linkedMapOf<String, Any?>(
            "segments" to segments,
            "quality" to data.longOrNull("quality"),
            "qualities" to parseQualities(data),
            "durationMs" to durationMs
        )
    }

    suspend fun danmaku(cid: Long): List<BilibiliDanmaku> {
        if (cid <= 0L) throw unsupported("B站分P编号无效")
        val response = request("$API_BASE/x/v1/dm/list.so?oid=$cid")
        if (response.status !in 200..299) throw classifyHttpFailure(response.status)
        return withContext(Dispatchers.Default) { BilibiliDanmakuParser.parse(response.body) }
    }

    private suspend fun getJson(url: String): JSONObject {
        val response = request(url)
        if (response.status !in 200..299) throw classifyHttpFailure(response.status)

        val root = try {
            JSONObject(response.body)
        } catch (e: JSONException) {
            throw PlatformException(FailureKind.PARSE, "B站返回的数据格式错误", e)
        }
        val code = root.longOrNull("code")
            ?: throw parseFailure("B站响应缺少有效业务码")
        if (code != 0L) throw businessFailure(code)

        val data = root.optJSONObject("data")
        val voucher = root.stringOrNull("v_voucher") ?: data?.stringOrNull("v_voucher")
        if (!voucher.isNullOrBlank()) throw failure(FailureKind.CHALLENGE)
        return root
    }

    private suspend fun request(url: String): HttpResponse {
        return try {
            transport.get(url, REQUEST_HEADERS)
        } catch (e: CancellationException) {
            throw e
        } catch (e: PlatformException) {
            throw PlatformException(e.kind, messageForKind(e.kind), e)
        } catch (e: Exception) {
            throw PlatformException(FailureKind.NETWORK, messageForKind(FailureKind.NETWORK), e)
        }
    }

    private fun parseRelatedItem(item: JSONObject): Map<String, Any?> {
        val bvid = item.stringOrNull("bvid")
        val aid = item.longOrNull("aid")
        val id = bvid ?: aid?.let { "av$it" }
            ?: throw parseFailure("B站相关推荐项缺少视频标识")
        val title = item.stringOrNull("title")
            ?: throw parseFailure("B站相关推荐项缺少标题")
        val owner = item.optJSONObject("owner")
        val stat = item.optJSONObject("stat")
        return linkedMapOf<String, Any?>(
            "id" to id,
            "title" to title,
            "author" to (owner?.stringOrNull("name") ?: item.stringOrNull("author")),
            "cover" to imageUrl(item.stringOrNull("pic")),
            "duration" to durationSeconds(item.opt("duration")),
            "views" to (stat?.longOrNull("view") ?: item.longOrNull("play")),
            "comments" to (stat?.longOrNull("reply") ?: item.longOrNull("video_review")),
            "url" to "https://www.bilibili.com/video/$id"
        )
    }

    private fun parseComment(reply: JSONObject): Map<String, Any?> {
        val member = reply.optJSONObject("member")
        val content = reply.optJSONObject("content")
        return linkedMapOf<String, Any?>(
            "id" to reply.longOrNull("rpid"),
            "author" to member?.stringOrNull("uname"),
            "avatar" to imageUrl(member?.stringOrNull("avatar") ?: member?.stringOrNull("face")),
            // `message` is already the platform's plain comment text; do not
            // stringify the enclosing content object or interpret its markup.
            "message" to content?.stringOrNull("message"),
            "likes" to reply.longOrNull("like"),
            "publishedAt" to reply.longOrNull("ctime"),
            // `rcount` is the real child-reply count. The v2 reply endpoint may
            // omit the child list, so it is not represented as loaded replies.
            "replies" to reply.longOrNull("rcount")
        )
    }

    private fun parsePages(data: JSONObject): List<Map<String, Any?>> {
        if (!data.has("pages") || data.isNull("pages")) return emptyList()
        val pages = data.optJSONArray("pages") ?: throw parseFailure("B站分P列表格式错误")
        return buildList<Map<String, Any?>>(pages.length()) {
            for (index in 0 until pages.length()) {
                val item = pages.optJSONObject(index) ?: throw parseFailure("B站分P项格式错误")
                add(
                    linkedMapOf<String, Any?>(
                        "cid" to item.longOrNull("cid"),
                        "title" to item.stringOrNull("part"),
                        "duration" to item.longOrNull("duration"),
                        "page" to item.longOrNull("page")
                    )
                )
            }
        }
    }

    private fun statsMap(stat: JSONObject?): Map<String, Any?> = linkedMapOf<String, Any?>(
        "views" to stat?.longOrNull("view"),
        "likes" to stat?.longOrNull("like"),
        "coins" to stat?.longOrNull("coin"),
        "favorites" to stat?.longOrNull("favorite"),
        "shares" to stat?.longOrNull("share"),
        "comments" to stat?.longOrNull("reply"),
        "danmaku" to stat?.longOrNull("danmaku")
    )

    private fun parseSeries(data: JSONObject): Map<String, Any?>? {
        val ugc = data.optJSONObject("ugc_season")
        val id = ugc?.longOrNull("id") ?: data.longOrNull("season_id")
        val title = ugc?.stringOrNull("title") ?: data.stringOrNull("season_title")
        if (id == null && title == null) return null
        return linkedMapOf<String, Any?>("id" to id, "title" to title)
    }

    private fun parseQualities(data: JSONObject): List<Map<String, Any?>> {
        val ids = data.optJSONArray("accept_quality") ?: return emptyList()
        val labels = data.optJSONArray("accept_description")
        return buildList<Map<String, Any?>>(ids.length()) {
            for (index in 0 until ids.length()) {
                val id = nullableLong(ids.opt(index)) ?: continue
                add(
                    linkedMapOf<String, Any?>(
                        "id" to id,
                        "label" to labels?.opt(index)?.takeUnless { it == JSONObject.NULL }?.toString()
                    )
                )
            }
        }
    }

    private fun parseStringArray(value: Any?): List<String> {
        if (value == null || value == JSONObject.NULL) return emptyList()
        val array = value as? JSONArray ?: throw parseFailure("B站备用地址列表格式错误")
        return buildList<String>(array.length()) {
            for (index in 0 until array.length()) {
                val item = array.opt(index)
                if (item != null && item != JSONObject.NULL) {
                    item.toString().takeIf { it.isNotBlank() }?.let { add(it) }
                }
            }
        }
    }

    private fun durationSeconds(value: Any?): Long? {
        if (value == null || value == JSONObject.NULL) return null
        if (value is Number) return numberLong(value)
        val text = value.toString().trim()
        text.toLongOrNull()?.let { return it }
        val pieces = text.split(':')
        if (pieces.size !in 2..3 || pieces.any { it.toLongOrNull() == null }) return null
        val numbers = pieces.map { it.toLong() }
        if (numbers.any { it < 0L }) return null
        return when (numbers.size) {
            2 -> numbers[0] * 60L + numbers[1]
            else -> numbers[0] * 3600L + numbers[1] * 60L + numbers[2]
        }
    }

    private fun imageUrl(value: String?): String? {
        if (value.isNullOrBlank()) return null
        return if (value.startsWith("//")) "https:$value" else value
    }

    private fun classifyHttpFailure(status: Int): PlatformException {
        val kind = when {
            status == 401 -> FailureKind.LOGIN_REQUIRED
            status == 403 -> FailureKind.CHALLENGE
            status == 412 || status == 429 -> FailureKind.RATE_LIMITED
            status == 400 -> FailureKind.PARSE
            status in 500..599 -> FailureKind.NETWORK
            status !in 200..299 -> FailureKind.NETWORK
            else -> FailureKind.PARSE
        }
        return failure(kind)
    }

    private fun businessFailure(code: Long): PlatformException {
        val kind = when (code) {
            -101L -> FailureKind.LOGIN_REQUIRED
            -352L, -403L -> FailureKind.CHALLENGE
            -412L -> FailureKind.RATE_LIMITED
            -400L, -404L -> FailureKind.UNSUPPORTED
            else -> FailureKind.PARSE
        }
        return failure(kind)
    }

    private fun failure(kind: FailureKind): PlatformException =
        PlatformException(kind, messageForKind(kind))

    private fun parseFailure(message: String): PlatformException =
        PlatformException(FailureKind.PARSE, message)

    private fun unsupported(message: String): PlatformException =
        PlatformException(FailureKind.UNSUPPORTED, message)

    private fun messageForKind(kind: FailureKind): String = when (kind) {
        FailureKind.LOGIN_REQUIRED -> "B站需要登录"
        FailureKind.CHALLENGE -> "B站触发验证，请稍后重试"
        FailureKind.RATE_LIMITED -> "B站请求频繁，请稍后重试"
        FailureKind.SIGNATURE -> "B站签名失效，请稍后重试"
        FailureKind.PARSE -> "B站接口返回异常"
        FailureKind.NETWORK -> "B站网络请求失败，请稍后重试"
        else -> "B站接口暂不支持此请求"
    }

    private data class VideoId(val bvid: String?, val aid: Long?) {
        val query: String
            get() = bvid?.let { "bvid=$it" } ?: "aid=$aid"

        companion object {
            private val BVID_PATTERN = Regex("BV[A-Za-z0-9]{10}")
            private val AVID_PATTERN = Regex("av([1-9][0-9]*)")
            private val AID_PATTERN = Regex("[1-9][0-9]*")

            fun parse(raw: String): VideoId {
                if (BVID_PATTERN.matches(raw)) return VideoId(bvid = raw, aid = null)
                val avMatch = AVID_PATTERN.matchEntire(raw)
                if (avMatch != null) {
                    val aid = avMatch.groupValues[1].toLongOrNull()
                        ?: throw invalidVideoId()
                    return VideoId(bvid = null, aid = aid)
                }
                if (AID_PATTERN.matches(raw)) {
                    val aid = raw.toLongOrNull() ?: throw invalidVideoId()
                    return VideoId(bvid = null, aid = aid)
                }
                throw invalidVideoId()
            }
        }
    }
}

private fun JSONObject.stringOrNull(key: String): String? {
    val value = opt(key) ?: return null
    if (value == JSONObject.NULL) return null
    return value.toString().takeIf { it.isNotBlank() }
}

private fun JSONObject.longOrNull(key: String): Long? = nullableLong(opt(key))

private fun JSONObject.booleanOrNull(key: String): Boolean? {
    val value = opt(key) ?: return null
    if (value == JSONObject.NULL) return null
    return when (value) {
        is Boolean -> value
        is Number -> numberLong(value)?.let { it != 0L }
        is String -> when (value.lowercase()) {
            "true", "1" -> true
            "false", "0" -> false
            else -> null
        }
        else -> null
    }
}

private fun nullableLong(value: Any?): Long? = when (value) {
    null, JSONObject.NULL -> null
    is Number -> numberLong(value)
    is String -> value.trim().toLongOrNull()
    else -> null
}

private fun numberLong(value: Number): Long? {
    val double = value.toDouble()
    if (!double.isFinite() || double < Long.MIN_VALUE.toDouble() || double > Long.MAX_VALUE.toDouble()) return null
    if ((value is Double || value is Float) && double % 1.0 != 0.0) return null
    return value.toLong()
}

private fun invalidVideoId(): PlatformException =
    PlatformException(FailureKind.UNSUPPORTED, "B站视频编号格式无效")
