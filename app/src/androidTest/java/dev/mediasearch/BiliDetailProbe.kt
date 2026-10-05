package dev.mediasearch

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import android.os.SystemClock
import dev.mediasearch.bilibili.BilibiliDetailClient
import dev.mediasearch.core.HttpResponse
import dev.mediasearch.core.HttpTransport
import dev.mediasearch.core.PlatformException
import dev.mediasearch.network.CronetTransport
import dev.mediasearch.session.SessionStore
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

/** Explicit developer-only live smoke probe. Reports shapes, never Cookies/media URLs. */
class BiliDetailProbe : Instrumentation() {
    private var bvid = "BV1xx411c7mD"
    override fun onCreate(arguments: Bundle?) {
        bvid = arguments?.getString("bvid") ?: bvid
        start()
    }
    override fun onStart() {
        val report = JSONObject()
        val calls = JSONArray()
        report.put("calls", calls)
        runBlocking {
            val transport = CronetTransport(targetContext, SessionStore(targetContext))
            val client = BilibiliDetailClient(object : HttpTransport {
                override suspend fun get(url: String, headers: Map<String, String>): HttpResponse {
                    val started = SystemClock.elapsedRealtime()
                    val response = transport.get(url, headers)
                    calls.put(JSONObject().put("path", URI(url).path).put("status", response.status)
                        .put("elapsedMs", SystemClock.elapsedRealtime() - started)
                        .put("code", runCatching { JSONObject(response.body).opt("code") }.getOrNull()))
                    return response
                }
            })
            try {
                val detail = client.detail(bvid)
                val aid = (detail["aid"] as Number).toLong()
                val cid = (detail["cid"] as Number).toLong()
                report.put("detail", JSONObject(detail).apply { remove("cover") })
                val related = client.related(bvid)
                report.put("relatedCount", related.size)
                val comments = client.comments(aid)
                report.put("commentCount", (comments["items"] as List<*>).size)
                val media = client.playback(bvid, cid)
                @Suppress("UNCHECKED_CAST")
                val segments = media["segments"] as List<Map<String, Any?>>
                report.put("playback", JSONObject().put("quality", media["quality"])
                    .put("segments", segments.size).put("durationMs", media["durationMs"])
                    .put("hosts", JSONArray(segments.map { URI(it["url"] as String).host })))
                report.put("complete", true)
            } catch (error: PlatformException) {
                report.put("complete", false).put("failure", error.kind.name).put("message", error.message)
            } catch (error: Exception) {
                report.put("complete", false).put("failure", error.javaClass.simpleName)
            } finally { transport.close() }
        }
        finish(if (report.optBoolean("complete")) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString("report", report.toString()) })
    }
}
