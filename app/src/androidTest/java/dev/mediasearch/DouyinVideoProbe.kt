package dev.mediasearch

import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import dev.mediasearch.bilibili.BilibiliPlayerView
import dev.mediasearch.core.Platform
import dev.mediasearch.core.SearchItem
import dev.mediasearch.douyin.DouyinVideoActivity
import dev.mediasearch.douyin.DouyinVideoDetail
import org.json.JSONArray
import org.json.JSONObject

/** Opt-in developer evidence: actual Flutter view, native media, and real input events. No signed URLs/cookies. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class DouyinVideoProbe : Instrumentation() {
    private var args = Bundle()
    private lateinit var host: DouyinVideoActivity
    private val playerField = DouyinVideoActivity::class.java.getDeclaredField("player").apply { isAccessible = true }
    private val viewField = DouyinVideoActivity::class.java.getDeclaredField("playerView").apply { isAccessible = true }
    private val activeField = DouyinVideoActivity::class.java.getDeclaredField("active").apply { isAccessible = true }
    private val fullscreenField = DouyinVideoActivity::class.java.getDeclaredField("fullscreen").apply { isAccessible = true }
    override fun onCreate(arguments: Bundle?) { args = arguments ?: Bundle(); start() }
    override fun onStart() {
        val report = JSONObject()
        val checks = JSONArray()
        report.put("checks", checks)
        val long = args.getString("scenario") == "long"
        val firstId = args.getString("id") ?: if (long) "7680556202438282546" else "7692362378063272891"
        val nextId = args.getString("nextId") ?: "7690465308934491418"
        fun item(id: String) = SearchItem(id, Platform.DOUYIN, "", "", "", "https://www.douyin.com/video/$id")
        val began = SystemClock.elapsedRealtime()
        try {
            // Explicit developer-only repair for the one history row written by
            // an unreleased probe build. No clearing data or touching other IDs.
            if (args.getString("repairDevMetrics") == "true") repairProbeHistory(firstId)
            val model = onMain { SearchViewModel(targetContext.applicationContext as Application) }
            host = startActivitySync(DouyinVideoActivity.intent(targetContext, model, item(firstId),
                listOf(item(firstId), item(nextId)), emptyMap(), args.getString("dark") != "false")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as DouyinVideoActivity
            var listenerAttached = false
            var firstFrameMs: Long? = null
            await("first frame", 60_000) {
                onMain {
                    val media = playerField.get(host) as? ExoPlayer
                    if (media != null && !listenerAttached) {
                        listenerAttached = true
                        media.addListener(object : Player.Listener {
                            override fun onRenderedFirstFrame() { if (firstFrameMs == null) firstFrameMs = SystemClock.elapsedRealtime() - began }
                        })
                    }
                    media?.playbackState == Player.STATE_READY && firstFrameMs != null && (viewField.get(host) as? BilibiliPlayerView)?.width != 0
                }
            }
            val detail = onMain { activeField.get(host) as DouyinVideoDetail }
            report.put("detail", JSONObject(detail.toMap())).put("firstFrameMs", firstFrameMs)
                .put("playerDurationMs", onMain { player().duration })
                .put("deviceWidthDp", host.resources.configuration.smallestScreenWidthDp)
            // READY/first-frame can precede Flutter removing the cover and
            // publishing platform-view accessibility bounds by a few frames.
            SystemClock.sleep(2_000)
            save("portrait")
            if (args.getString("gestures") != "false") {
                if (long) checkLong(checks) else checkShort(firstId, nextId, checks)
                checkFullscreen(checks)
                SystemClock.sleep(1_000)
                save("restored")
            }
            report.put("complete", true)
        } catch (error: Throwable) {
            report.put("complete", false).put("failure", error.javaClass.simpleName)
                .put("check", error.message?.takeIf { it.matches(Regex("[A-Za-z0-9 _:-]+")) } ?: "video check")
            if (::host.isInitialized) report.put("state", onMain {
                JSONObject().put("playState", (playerField.get(host) as? ExoPlayer)?.playbackState)
                    .put("errorCode", (playerField.get(host) as? ExoPlayer)?.playerError?.errorCodeName)
                    .put("activeId", (activeField.get(host) as? DouyinVideoDetail)?.item?.id)
                    .put("fullscreen", fullscreenField.getBoolean(host))
                    .put("finishing", host.isFinishing).put("destroyed", host.isDestroyed)
                    .put("focus", host.hasWindowFocus())
            })
        }
        val hold = args.getString("holdMs")?.toLongOrNull()?.coerceIn(0, 180_000) ?: 0
        if (hold > 0 && ::host.isInitialized) {
            sendStatus(0, Bundle().apply { putString("report", report.toString()) })
            SystemClock.sleep(hold)
        }
        if (::host.isInitialized && args.getString("leaveOpen") != "true") onMain { host.finish() }
        finish(if (report.optBoolean("complete")) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString("report", report.toString()) })
    }
    private fun repairProbeHistory(id: String) {
        val file = targetContext.getDatabasePath("local_library.db")
        if (!file.exists()) return
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            val where = "platform = ? AND item_id = ?"
            val values = arrayOf(Platform.DOUYIN.name, id)
            db.query("library_history", arrayOf("metric_counts"), where, values, null, null, null).use { rows ->
                if (!rows.moveToFirst()) return@use
                val counters = JSONObject(rows.getString(0))
                if (counters.has("views")) {
                    counters.remove("views")
                    db.update("library_history", ContentValues().apply { put("metric_counts", counters.toString()) }, where, values)
                }
            }
        }
    }
    private fun checkShort(firstId: String, nextId: String, checks: JSONArray) {
        check(onMain { player().repeatMode == Player.REPEAT_MODE_ONE }) { "short loop" }
        val area = bounds()
        val x = area.centerX().toFloat(); val y = area.top + area.height() * .3f
        tap(x, y)
        await("short tap pauses", 3_000) { onMain { !player().playWhenReady } }
        SystemClock.sleep(450)
        tap(x, y)
        await("short tap resumes", 3_000) { onMain { player().playWhenReady } }
        checks.put("short single tap pauses and resumes; repeat one")
        onMain { player().seekTo((player().duration - 700).coerceAtLeast(0)); player().play() }
        await("short loops at end", 15_000) { onMain { player().currentPosition < 5_000 && player().playWhenReady && player().playbackState == Player.STATE_READY } }
        checks.put("short reaches end and loops to start")
        checkSeek(checks, "short")
        swipe(x, area.top + area.height() * .45f, x, area.top + area.height() * .10f)
        await("short next", 40_000) { onMain { player().currentMediaItem?.mediaId == nextId && player().playbackState == Player.STATE_READY } }
        checks.put("vertical swipe selects next actual queue item")
        val nextArea = bounds()
        swipe(nextArea.centerX().toFloat(), nextArea.top + nextArea.height() * .15f,
            nextArea.centerX().toFloat(), nextArea.top + nextArea.height() * .5f)
        await("short previous", 40_000) { onMain { player().currentMediaItem?.mediaId == firstId && player().playbackState == Player.STATE_READY } }
        checks.put("vertical swipe selects previous cached queue item")
    }
    private fun checkLong(checks: JSONArray) {
        check(onMain { player().repeatMode == Player.REPEAT_MODE_OFF }) { "long repeat off" }
        val area = bounds(); val x = area.centerX().toFloat(); val y = area.top + area.height() * .3f
        onMain { view().hideController(); player().play() }
        tap(x, y)
        await("long single controls", 3_000) { onMain { player().playWhenReady && view().isControllerFullyVisible } }
        SystemClock.sleep(450)
        doubleTap(x, y)
        await("long double pause", 3_000) { onMain { !player().playWhenReady } }
        SystemClock.sleep(450)
        doubleTap(x, y)
        await("long double resume", 3_000) { onMain { player().playWhenReady } }
        checks.put("long single controls and double pause-resume")
        checkSeek(checks, "long")
    }
    private fun checkSeek(checks: JSONArray, mode: String) {
        onMain { player().pause(); view().hideController(); player().seekTo(20_000) }
        await("seek ready", 15_000) { onMain { player().playbackState == Player.STATE_READY } }
        val area = bounds(); val y = area.top + area.height() * .3f
        val before = onMain { player().currentPosition }
        swipe(area.left + area.width() * .30f, y, area.left + area.width() * .65f, y)
        await("right seek", 3_000) { onMain { player().currentPosition > before + 10_000 } }
        val forward = onMain { player().currentPosition }
        swipe(area.left + area.width() * .65f, y, area.left + area.width() * .30f, y)
        await("left seek", 3_000) { onMain { player().currentPosition < forward - 10_000 && !player().playWhenReady } }
        checks.put(JSONObject().put("seekMode", mode).put("before", before).put("forward", forward)
            .put("rewind", onMain { player().currentPosition }))
        onMain { player().play() }
    }
    private fun checkFullscreen(checks: JSONArray) {
        val beganLandscape = onMain { host.resources.configuration.screenWidthDp > host.resources.configuration.screenHeightDp }
        onMain { view().showController(); view().findViewById<android.view.View>(androidx.media3.ui.R.id.exo_fullscreen).performClick() }
        // Portrait media remains fitted vertically inside a landscape window.
        // Check the Activity's orientation, not the video's own aspect ratio.
        await("fullscreen landscape", 12_000) { onMain { fullscreenField.getBoolean(host) && host.hasWindowFocus() && view().width > 0 && host.resources.configuration.screenWidthDp > host.resources.configuration.screenHeightDp } }
        SystemClock.sleep(800)
        save("fullscreen")
        // UiAutomation synthetic KEYCODE_BACK did not reach the API 35
        // system back dispatcher. Use the real accessibility global action.
        check(uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)) { "back action accepted" }
        await("back exits fullscreen", 12_000) { onMain { !host.isFinishing && !fullscreenField.getBoolean(host) } }
        await("restored orientation", 12_000) { onMain { host.hasWindowFocus() &&
            (host.resources.configuration.screenWidthDp > host.resources.configuration.screenHeightDp) == beganLandscape } }
        checks.put("landscape immersive fullscreen; system back returns to detail")
    }
    private fun player() = checkNotNull(playerField.get(host) as? ExoPlayer)
    private fun view() = checkNotNull(viewField.get(host) as? BilibiliPlayerView)
    private fun bounds(): Rect {
        val id = onMain { view().resources.getResourceName(view().id) }
        val node = uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByViewId(id)?.firstOrNull()
        return node?.let { Rect().also { area -> it.getBoundsInScreen(area) } }
            ?: onMain { Rect().also { check(view().getGlobalVisibleRect(it)) { "view bounds" } } }
    }
    private fun save(label: String) {
        uiAutomation.takeScreenshot()?.let { bitmap ->
            java.io.File(targetContext.filesDir, "douyin-probe-$label.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }
    private fun tap(x: Float, y: Float) { val down = SystemClock.uptimeMillis(); event(0, down, down, x, y); event(1, down, down + 40, x, y) }
    private fun doubleTap(x: Float, y: Float) { tap(x, y); SystemClock.sleep(90); tap(x, y); SystemClock.sleep(350) }
    private fun swipe(x1: Float, y1: Float, x2: Float, y2: Float) {
        val down = SystemClock.uptimeMillis(); event(0, down, down, x1, y1)
        for (step in 1..12) { SystemClock.sleep(18); val ratio = step / 12f
            event(2, down, SystemClock.uptimeMillis(), x1 + (x2 - x1) * ratio, y1 + (y2 - y1) * ratio) }
        event(1, down, SystemClock.uptimeMillis(), x2, y2); SystemClock.sleep(180)
    }
    private fun event(action: Int, down: Long, time: Long, x: Float, y: Float) {
        val e = MotionEvent.obtain(down, time, action, x, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
        try { check(uiAutomation.injectInputEvent(e, true)) { "touch injection" } } finally { e.recycle() }
    }
    private fun await(label: String, timeout: Long, condition: () -> Boolean) {
        val until = SystemClock.elapsedRealtime() + timeout
        while (!condition()) { check(SystemClock.elapsedRealtime() < until) { label }; SystemClock.sleep(100) }
    }
    private fun <T> onMain(block: () -> T): T { var outcome: Result<T>? = null
        runOnMainSync { outcome = runCatching(block) }; return checkNotNull(outcome).getOrThrow() }
}
