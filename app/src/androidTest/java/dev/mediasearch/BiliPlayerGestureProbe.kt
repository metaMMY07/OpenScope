package dev.mediasearch

import android.app.Activity
import android.app.Instrumentation
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Rect
import android.graphics.Bitmap
import android.media.AudioManager
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import dev.mediasearch.bilibili.BilibiliPhoneActivity
import dev.mediasearch.bilibili.BilibiliPlayerView
import org.json.JSONArray
import org.json.JSONObject

/** Opt-in, real Flutter platform-view touch checks; reports no account data or media URLs. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class BiliPlayerGestureProbe : Instrumentation() {
    private var video = "BV1xx411c7mD"
    private var holdMs = 0L
    override fun onCreate(arguments: Bundle?) {
        video = arguments?.getString("bvid") ?: video
        holdMs = arguments?.getString("holdMs")?.toLongOrNull()?.coerceIn(0, 180_000) ?: 0
        start()
    }

    override fun onStart() {
        uiAutomation.serviceInfo = uiAutomation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        }
        val report = JSONObject()
        val checks = JSONArray()
        report.put("checks", checks)
        var activity: BilibiliPhoneActivity? = null
        try {
            activity = startActivitySync(Intent(targetContext, BilibiliPhoneActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra("id", video); putExtra("title", "播放器手势验证"); putExtra("dark", true)
            }) as BilibiliPhoneActivity
            val host = activity
            val playerField = BilibiliPhoneActivity::class.java.getDeclaredField("player").apply { isAccessible = true }
            val viewField = BilibiliPhoneActivity::class.java.getDeclaredField("playerView").apply { isAccessible = true }
            var media: ExoPlayer? = null
            var surface: BilibiliPlayerView? = null
            await("ready", 40_000) {
                onMain {
                    media = playerField.get(host) as? ExoPlayer
                    surface = viewField.get(host) as? BilibiliPlayerView
                    media?.playbackState == Player.STATE_READY && (surface?.width ?: 0) > 0
                }
            }
            val player = checkNotNull(media)
            val view = checkNotNull(surface)
            val fullscreenField = BilibiliPhoneActivity::class.java.getDeclaredField("fullscreen").apply { isAccessible = true }
            val beganLandscape = onMain { host.resources.configuration.screenWidthDp > host.resources.configuration.screenHeightDp }
            report.put("smallestWidthDp", onMain { host.resources.configuration.smallestScreenWidthDp })
            // Player READY can precede Flutter removing the cover/loading overlay by a frame.
            SystemClock.sleep(1_000)
            check(onMain { player.playWhenReady })
            checkGestureSet(host, player, view, "embedded", checks)
            checkOptions(host, player, view, checks)

            onMain { view.showController(); view.findViewById<View>(androidx.media3.ui.R.id.exo_fullscreen).performClick() }
            await("landscape", 10_000) { onMain { view.width > view.height } }
            SystemClock.sleep(1_000)
            check(onMain { viewField.get(host) === view && playerField.get(host) === player }) { "one native player in fullscreen" }
            checkGestureSet(host, player, view, "landscape", checks)
            check(uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)) { "back accepted" }
            await("back restores detail", 12_000) { onMain {
                !host.isFinishing && !fullscreenField.getBoolean(host) &&
                (host.resources.configuration.screenWidthDp > host.resources.configuration.screenHeightDp) == beganLandscape
            } }
            SystemClock.sleep(800)
            check(onMain { viewField.get(host) === view && playerField.get(host) === player }) { "one native player after back" }
            checks.put("fullscreen keeps one player; system back restores detail and orientation")
            uiAutomation.takeScreenshot()?.let { bitmap ->
                java.io.File(targetContext.filesDir, "bili-gesture-restored.png").outputStream().use {
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                bitmap.recycle()
            }
            report.put("complete", true)
            if (holdMs > 0) {
                sendStatus(0, Bundle().apply { putString("report", report.toString()) })
                SystemClock.sleep(holdMs)
            }
        } catch (error: Throwable) {
            report.put("complete", false).put("failure", error.javaClass.simpleName)
                .put("check", error.message?.takeIf { it.matches(Regex("[A-Za-z0-9 _:-]+")) } ?: "gesture check")
            if (holdMs > 0) {
                sendStatus(0, Bundle().apply { putString("report", report.toString()) })
                SystemClock.sleep(holdMs)
            }
        } finally {
            if (report.optBoolean("complete")) activity?.let { host -> onMain { host.finish() } }
        }
        finish(if (report.optBoolean("complete")) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString("report", report.toString()) })
    }

    private fun checkOptions(host: BilibiliPhoneActivity, player: ExoPlayer, view: BilibiliPlayerView, checks: JSONArray) {
        onMain { view.showController() }
        val area = bounds(view)
        for (id in listOf(dev.mediasearch.R.id.bili_speed, dev.mediasearch.R.id.bili_quality, dev.mediasearch.R.id.bili_danmaku)) {
            val button = onMain { checkNotNull(view.findViewById<View>(id)) }
            check(area.contains(bounds(button))) { "option button fits viewport" }
        }
        check(onMain { view.findViewById<View>(androidx.media3.ui.R.id.exo_settings) == null }) { "gear removed from Bili" }
        checks.put("three independent option buttons fit viewport; Bili gear removed")
        fun field(name: String): Any? = onMain { BilibiliPhoneActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(host) }
        fun call(method: String, args: Map<String, Any?>): Any? {
            val latch = java.util.concurrent.CountDownLatch(1)
            var value: Any? = null
            var failure: String? = null
            val result = object : io.flutter.plugin.common.MethodChannel.Result {
                override fun success(result: Any?) { value = result; latch.countDown() }
                override fun error(code: String, message: String?, details: Any?) { failure = code; latch.countDown() }
                override fun notImplemented() { failure = "NOT_IMPLEMENTED"; latch.countDown() }
            }
            onMain {
                BilibiliPhoneActivity::class.java.getDeclaredMethod("handle", io.flutter.plugin.common.MethodCall::class.java, io.flutter.plugin.common.MethodChannel.Result::class.java)
                    .apply { isAccessible = true }.invoke(host, io.flutter.plugin.common.MethodCall(method, args), result)
            }
            check(latch.await(25, java.util.concurrent.TimeUnit.SECONDS)) { "option response timed out" }
            check(failure == null) { "option response failed" }
            return value
        }
        val selection = field("selection") as Int
        onMain { player.pause(); player.seekTo(10_000) }
        await("option seek ready", 12_000) { onMain { player.playbackState == Player.STATE_READY } }
        // Exercise the actual native button -> Dart sheet -> Kotlin selection path.
        onMain { view.showController() }
        SystemClock.sleep(600)
        val speedButton = bounds(onMain { view.findViewById<View>(dev.mediasearch.R.id.bili_speed) })
        checks.put(JSONObject().put("speedButtonBounds", speedButton.toShortString()))
        tap(speedButton.centerX().toFloat(), speedButton.centerY().toFloat())
        SystemClock.sleep(800)
        val speedChoice = uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByText("1.5x")?.firstOrNull()
        var screenshotHeight = 0
        uiAutomation.takeScreenshot()?.let { bitmap ->
            screenshotHeight = bitmap.height
            java.io.File(targetContext.filesDir, "bili-options-speed.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
        if (speedChoice != null) {
            val speedBounds = Rect().also { speedChoice.getBoundsInScreen(it) }
            tap(speedBounds.centerX().toFloat(), speedBounds.centerY().toFloat())
        } else {
            // Flutter semantics are absent under this emulator's UiAutomation. Use the
            // visually checked 56dp ListTile and 24dp bottom inset, then verify real playback.
            check(screenshotHeight > 0) { "speed sheet screenshot" }
            val density = onMain { host.resources.displayMetrics.density }
            val choiceY = screenshotHeight - (24 + 56 * 1.5f) * density
            checks.put(JSONObject().put("speedSheetTapY", choiceY))
            tap(area.centerX().toFloat(), choiceY)
        }
        await("speed choice changes player", 5_000) { onMain { player.playbackParameters.speed == 1.5f } }
        check(onMain { player.playbackParameters.speed == 1.5f && !player.playWhenReady }) { "speed updates native player" }
        checks.put("native speed changes to 1.5x without resuming")
        val options = field("qualities") as? List<*> ?: emptyList<Any>()
        val chosen = options.mapNotNull { ((it as? Map<*, *>)?.get("id") as? Number)?.toInt() }.let { if (32 in it) 32 else it.firstOrNull() }
        if (chosen != null) {
            val page = call("quality", mapOf("value" to chosen, "selection" to selection)) as Map<*, *>
            await("quality switch ready", 20_000) { onMain { player.playbackState == Player.STATE_READY } }
            check(onMain { !player.playWhenReady && player.playbackParameters.speed == 1.5f && absDiff(player.currentPosition, 10_000) < 1500 }) { "quality preserves position pause and speed" }
            checks.put(JSONObject().put("requestedQuality", chosen).put("returnedQuality", page["quality"])
                .put("preservedPositionMs", onMain { player.currentPosition }).put("preservedPaused", !onMain { player.playWhenReady }))
        }
        val dm = call("danmaku", mapOf("enabled" to true, "selection" to selection)) as Map<*, *>
        checks.put(JSONObject().put("danmakuEnabled", dm["enabled"]).put("danmakuCount", dm["count"]))
        val comments = field("danmakuItems") as? List<*>
        val first = comments?.firstOrNull() as? dev.mediasearch.bilibili.BilibiliDanmaku
        if (first != null) {
            onMain { player.seekTo(first.timeMs + 2500); view.refreshDanmaku(); view.showController() }
            await("danmaku seek ready", 12_000) { onMain { player.playbackState == Player.STATE_READY } }
            SystemClock.sleep(900)
            uiAutomation.takeScreenshot()?.let { bitmap ->
                java.io.File(targetContext.filesDir, "bili-options-danmaku.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
            }
        }
        val disabled = call("danmaku", mapOf("enabled" to false, "selection" to selection)) as Map<*, *>
        check(disabled["enabled"] == false) { "danmaku switches off" }
        call("speed", mapOf("value" to 1.0))
        onMain { player.play() }
    }

    private fun checkGestureSet(host: BilibiliPhoneActivity, player: ExoPlayer, view: BilibiliPlayerView, mode: String, checks: JSONArray) {
        onMain { view.hideController(); player.play() }
        val area = bounds(view)
        val x = area.centerX().toFloat()
        val y = area.top + area.height() * .35f
        tap(x, y)
        await("single tap $mode", 3_000) { onMain { player.playWhenReady && view.isControllerFullyVisible } }
        checks.put(JSONObject().put("singleTap", mode).put("bounds", area.toShortString())
            .put("tapX", x).put("tapY", y).put("playing", onMain { player.playWhenReady })
            .put("controls", onMain { view.isControllerFullyVisible })
            .put("focused", onMain { view.hasWindowFocus() })
            .put("touchReceived", onMain {
                BilibiliPlayerView::class.java.getDeclaredField("seekStart").apply { isAccessible = true }.get(view) != null
            }))
        uiAutomation.takeScreenshot()?.let { bitmap ->
            java.io.File(targetContext.filesDir, "bili-gesture-$mode.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            bitmap.recycle()
        }
        checks.put("single tap shows controls without pausing:$mode")

        doubleTap(x, y)
        await("double pause $mode", 3_000) { onMain { !player.playWhenReady } }
        tap(x, y)
        SystemClock.sleep(450)
        check(onMain { !player.playWhenReady }) { "single tap paused $mode" }
        doubleTap(x, y)
        await("double play $mode", 3_000) { onMain { player.playWhenReady } }
        checks.put("double tap pauses and resumes once:$mode")

        onMain { player.pause(); player.seekTo(60_000) }
        await("seek ready", 12_000) { onMain { player.playbackState == Player.STATE_READY } }
        val before = onMain { player.currentPosition }
        swipe(area.left + area.width() * .3f, y, area.left + area.width() * .65f, y)
        await("right seek $mode", 3_000) { onMain { player.currentPosition > before + 25_000 } }
        val forward = onMain { player.currentPosition }
        check(forward > before + 25_000 && !onMain { player.playWhenReady }) { "right seek $mode" }
        swipe(area.left + area.width() * .65f, y, area.left + area.width() * .3f, y)
        await("left seek $mode", 3_000) { onMain { player.currentPosition < forward - 25_000 } }
        val rewind = onMain { player.currentPosition }
        check(rewind < forward - 25_000 && !onMain { player.playWhenReady }) { "left seek $mode" }
        checks.put(JSONObject().put("swipe", mode).put("startMs", before).put("forwardMs", forward).put("rewindMs", rewind))

        val audio = targetContext.getSystemService(android.content.Context.AUDIO_SERVICE) as AudioManager
        val original = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val maximum = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (!audio.isVolumeFixed && maximum > 1) {
            try {
                val baseline = maximum / 2
                onMain { audio.setStreamVolume(AudioManager.STREAM_MUSIC, baseline, 0) }
                // Stay above the visible controls. A paused seek may show them again as it buffers.
                val volumeTop = area.top + area.height() * .20f
                val volumeBottom = area.top + area.height() * .45f
                val volumeX = area.left + area.width() * .75f
                swipe(volumeX, volumeTop, volumeX, volumeBottom)
                val lower = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                check(lower < baseline) { "swipe volume down $mode" }
                swipe(volumeX, volumeBottom, volumeX, volumeTop)
                val higher = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                check(higher > lower) { "swipe volume up $mode" }
                checks.put(JSONObject().put("volume", mode).put("initial", baseline).put("down", lower).put("up", higher).put("maximum", maximum))
            } finally { onMain { audio.setStreamVolume(AudioManager.STREAM_MUSIC, original, 0) } }
        } else checks.put("fixed-volume device:$mode")
        val originalBrightness = onMain { host.window.attributes.screenBrightness }
        val beforeBrightnessVolume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        try {
            onMain { host.window.attributes = host.window.attributes.apply { screenBrightness = .5f } }
            val brightnessX = area.left + area.width() * .25f
            val brightnessTop = area.top + area.height() * .20f
            val brightnessBottom = area.top + area.height() * .45f
            swipe(brightnessX, brightnessTop, brightnessX, brightnessBottom)
            val lower = onMain { host.window.attributes.screenBrightness }
            check(lower < .5f) { "left swipe dims $mode" }
            swipe(brightnessX, brightnessBottom, brightnessX, brightnessTop)
            val higher = onMain { host.window.attributes.screenBrightness }
            check(higher > lower) { "left swipe brightens $mode" }
            check(audio.getStreamVolume(AudioManager.STREAM_MUSIC) == beforeBrightnessVolume) { "left swipe keeps volume $mode" }
            checks.put(JSONObject().put("brightness", mode).put("initial", .5).put("down", lower).put("up", higher))
        } finally { onMain { host.window.attributes = host.window.attributes.apply { screenBrightness = originalBrightness } } }
        check(absDiff(onMain { player.currentPosition }, rewind) < 1_000 && !onMain { player.playWhenReady }) { "vertical swipe $mode" }
        checks.put("left brightness and right volume do not seek or resume:$mode")

        onMain { view.showController() }
        val button = onMain { view.findViewById<View>(androidx.media3.ui.R.id.exo_play_pause) }
        val box = bounds(button)
        tap(box.centerX().toFloat(), box.centerY().toFloat())
        await("button play $mode", 3_000) { onMain { player.playWhenReady } }
        checks.put("explicit control buttons keep single tap:$mode")
        val playingBefore = onMain { player.currentPosition }
        swipe(area.left + area.width() * .3f, y, area.left + area.width() * .6f, y)
        await("playing seek $mode", 3_000) { onMain { player.currentPosition > playingBefore + 20_000 && player.playWhenReady } }
        checks.put("swipe keeps playing state:$mode")
    }

    private fun tap(x: Float, y: Float) {
        val down = SystemClock.uptimeMillis()
        event(MotionEvent.ACTION_DOWN, down, down, x, y)
        event(MotionEvent.ACTION_UP, down, down + 40, x, y)
    }
    private fun doubleTap(x: Float, y: Float) {
        tap(x, y)
        SystemClock.sleep(90)
        tap(x, y)
        SystemClock.sleep(350)
    }
    private fun swipe(x1: Float, y1: Float, x2: Float, y2: Float) {
        val down = SystemClock.uptimeMillis()
        event(MotionEvent.ACTION_DOWN, down, down, x1, y1)
        for (step in 1..12) {
            SystemClock.sleep(18)
            val ratio = step / 12f
            event(MotionEvent.ACTION_MOVE, down, SystemClock.uptimeMillis(), x1 + (x2 - x1) * ratio, y1 + (y2 - y1) * ratio)
        }
        event(MotionEvent.ACTION_UP, down, SystemClock.uptimeMillis(), x2, y2)
        SystemClock.sleep(150)
    }
    private fun event(action: Int, down: Long, time: Long, x: Float, y: Float) {
        val event = MotionEvent.obtain(down, time, action, x, y, 0).apply { source = android.view.InputDevice.SOURCE_TOUCHSCREEN }
        try { check(uiAutomation.injectInputEvent(event, true)) { "touch injection" } } finally { event.recycle() }
    }
    private fun bounds(view: View): Rect {
        val id = onMain { view.resources.getResourceName(view.id) }
        val node = uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByViewId(id)?.firstOrNull()
        return node?.let { Rect().also { bounds -> it.getBoundsInScreen(bounds) } }
            ?: onMain { Rect().also { check(view.getGlobalVisibleRect(it)) { "view bounds" } } }
    }
    private fun absDiff(first: Long, second: Long) = kotlin.math.abs(first - second)
    private fun await(label: String, timeout: Long, condition: () -> Boolean) {
        val until = SystemClock.elapsedRealtime() + timeout
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < until) { label }
            SystemClock.sleep(100)
        }
    }
    private fun <T> onMain(block: () -> T): T {
        var outcome: Result<T>? = null
        runOnMainSync { outcome = runCatching(block) }
        return checkNotNull(outcome).getOrThrow()
    }
}
