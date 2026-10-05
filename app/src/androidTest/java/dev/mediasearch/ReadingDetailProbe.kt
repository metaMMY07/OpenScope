package dev.mediasearch

import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import dev.mediasearch.core.*
import dev.mediasearch.network.CronetTransport
import dev.mediasearch.reading.ReadingPhoneActivity
import dev.mediasearch.session.LocalJsRuntime
import dev.mediasearch.session.SessionStore
import dev.mediasearch.xhs.XhsDetailClient
import dev.mediasearch.xhs.XhsPageClient
import dev.mediasearch.zhihu.ZhihuAdapter
import dev.mediasearch.zhihu.ZhihuDetailClient
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

/** Developer-only live reader evidence. Reports shape/identity, never Cookie or XHS URL tokens. */
class ReadingDetailProbe : Instrumentation() {
    private var args = Bundle()
    override fun onCreate(arguments: Bundle?) { args = arguments ?: Bundle(); start() }
    override fun onStart() {
        val report = JSONObject()
        val rows = JSONArray()
        var openItem: SearchItem? = null
        runBlocking {
            val sessions = SessionStore(targetContext)
            val transport = CronetTransport(targetContext, sessions)
            val js = LocalJsRuntime(targetContext)
            val zhihu = ZhihuAdapter(transport, { sessions.cookies(Platform.ZHIHU.cookieUrl) }, js::evaluate)
            val xhs = XhsPageClient(targetContext, sessions)
            val notes = XhsDetailClient(targetContext)
            try {
                val selected = args.getString("platform")
                for (platform in listOf(Platform.ZHIHU, Platform.XHS).filter { selected == null || it.name == selected }) {
                    val row = JSONObject().put("platform", platform.name)
                    val started = SystemClock.elapsedRealtime()
                    try {
                        val supplied = args.getString("url")
                        val item = if (supplied != null) {
                            val raw = SearchItem("probe", platform, "", "", "", supplied)
                            val ref = dev.mediasearch.reading.ReadingPolicy.reference(raw) ?: throw PlatformException(FailureKind.UNSUPPORTED, "详情URL无效")
                            raw.copy(id = if (platform == Platform.XHS) ref.id else "${ref.kind}:${ref.id}")
                        }
                            else withTimeout(20_000) {
                                val page = if (platform == Platform.XHS) xhs.search("咖啡", 1) else zhihu.search("Android", 1)
                                page.items.filter { dev.mediasearch.reading.ReadingPolicy.reference(it) != null }
                                    .getOrNull(args.getString("sample")?.toIntOrNull()?.coerceIn(0, 19) ?: 0)
                                    ?: throw PlatformException(FailureKind.PARSE, "没有可读取的详情样本")
                            }
                        val data = withTimeout(24_000) { if (platform == Platform.XHS) notes.detail(item) else ZhihuDetailClient(zhihu).detail(item) }
                        row.put("success", true).put("id", dev.mediasearch.reading.ReadingPolicy.reference(item)?.id)
                            .put("titleLength", data.item.title.length).put("blockCount", data.blocks.size)
                            .put("textChars", data.blocks.sumOf { it.text.length }).put("imageCount", data.images.size)
                            .put("limited", data.limited).put("stats", JSONObject(data.item.metricCounts))
                        if (platform == Platform.ZHIHU && args.getString("comments") == "true") {
                            try {
                                val client = dev.mediasearch.zhihu.ZhihuCommentsClient(zhihu)
                                val page = withTimeout(20_000) { client.comments(data.item) }
                                val items = page["items"] as? List<*> ?: emptyList<Any>()
                                row.put("commentSuccess", true).put("commentCount", items.size).put("commentsMore", page["hasMore"])
                                    .put("commentTextChars", items.sumOf { ((it as? Map<*, *>)?.get("content") as? String)?.length ?: 0 })
                                if (page["hasMore"] == true) {
                                    val next = withTimeout(20_000) { client.comments(data.item, page["cursor"] as? String ?: "") }
                                    row.put("secondPageCount", (next["items"] as? List<*>)?.size ?: 0)
                                }
                                val parent = items.firstOrNull { (((it as? Map<*, *>)?.get("replyCount") as? Number)?.toInt() ?: 0) > 0 } as? Map<*, *>
                                if (parent != null) {
                                    val replies = withTimeout(20_000) { client.comments(data.item, parentId = parent["id"] as? String) }
                                    row.put("replySuccess", true).put("replyCount", (replies["items"] as? List<*>)?.size ?: 0)
                                }
                            } catch (error: PlatformException) { row.put("commentSuccess", false).put("commentFailure", error.kind.name) }
                        }
                        if (args.getString("open") == platform.name) openItem = item
                    } catch (error: PlatformException) {
                        row.put("success", false).put("failure", error.kind.name).put("message", error.message)
                    } catch (_: TimeoutCancellationException) {
                        row.put("success", false).put("failure", "TIMEOUT")
                    } catch (error: Exception) {
                        row.put("success", false).put("failure", error.javaClass.simpleName)
                    }
                    row.put("elapsedMs", SystemClock.elapsedRealtime() - started)
                    rows.put(row)
                }
            } finally {
                withContext(Dispatchers.Main) { js.close(); xhs.close(); notes.close() }
                transport.close()
            }
        }
        openItem?.let { item ->
            val model = SearchViewModel(targetContext.applicationContext as Application)
            startActivitySync(ReadingPhoneActivity.intent(targetContext, model, item, emptyMap(), true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        report.put("results", rows).put("completed", true)
        val holdMs = args.getString("holdMs")?.toLongOrNull()?.coerceIn(0, 180_000) ?: 0
        if (openItem != null && holdMs > 0) {
            sendStatus(0, Bundle().apply { putString("report", report.toString()) })
            // Keeps the instrumented process alive for manual visual/gesture checks.
            Thread.sleep(holdMs)
        }
        finish(Activity.RESULT_OK, Bundle().apply { putString("report", report.toString()) })
    }
}
