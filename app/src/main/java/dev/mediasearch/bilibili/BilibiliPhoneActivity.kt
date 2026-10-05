package dev.mediasearch.bilibili

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.webkit.WebSettings
import androidx.activity.OnBackPressedCallback
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import dev.mediasearch.R
import dev.mediasearch.SearchViewModel
import dev.mediasearch.core.BrowserProfile
import dev.mediasearch.core.FailureKind
import dev.mediasearch.core.Platform
import dev.mediasearch.core.PlatformException
import dev.mediasearch.core.SearchItem
import io.flutter.embedding.android.FlutterFragmentActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.StandardMessageCodec
import io.flutter.plugin.platform.PlatformView
import io.flutter.plugin.platform.PlatformViewFactory
import java.lang.ref.WeakReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** One on-demand Flutter engine, sharing the existing Kotlin service/SQLite owner. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class BilibiliPhoneActivity : FlutterFragmentActivity() {
    companion object {
        private var parentModel = WeakReference<SearchViewModel>(null)
        fun intent(context: Context, model: SearchViewModel, item: SearchItem,
                   colors: Map<String, Int>, dark: Boolean): Intent {
            parentModel = WeakReference(model)
            return Intent(context, BilibiliPhoneActivity::class.java).apply {
                putExtra("id", BilibiliPhonePolicy.videoId(item.url) ?: item.id)
                putExtra("title", item.title); putExtra("author", item.author)
                putExtra("url", item.url); putExtra("cover", item.thumbnailUrl)
                putExtra("dark", dark)
                putExtra("colors", Bundle().apply { colors.forEach { (key, value) -> putInt(key, value) } })
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val model by lazy {
        parentModel.get() ?: ViewModelProvider(this)[SearchViewModel::class.java]
    }
    private var channel: MethodChannel? = null
    private var player: ExoPlayer? = null
    private var playerView: BilibiliPlayerView? = null
    private var selection = 0
    private var activeItem: SearchItem? = null
    private var fullscreen = false
    private val fullscreenBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            fullscreen(false)
            channel?.invokeMethod("fullscreenChanged", false)
        }
    }
    private var orientationBefore = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    private var resumePlayback = false
    private var foreground = false
    private var playbackGeneration = 0
    private var activePart = 1
    private var activeBvid = ""
    private var activeCid = 0L
    private var qualities = emptyList<Map<String, Any?>>()
    private var currentQuality: Number? = null
    private var danmakuEnabled = false
    private var danmakuItems = emptyList<BilibiliDanmaku>()
    private var danmakuCid = 0L
    private var danmakuJob: Job? = null
    private val pending = mutableSetOf<Job>()
    private val officialLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { outcome ->
        if (outcome.resultCode == Activity.RESULT_OK) channel?.invokeMethod("officialVerified", null)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this, fullscreenBack)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !intent.getBooleanExtra("dark", false)
            isAppearanceLightNavigationBars = !intent.getBooleanExtra("dark", false)
        }
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        channel = MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "openscope/bili_detail/v1")
        channel?.setMethodCallHandler(::handle)
        flutterEngine.platformViewsController.registry.registerViewFactory("openscope/bili_player",
            object : PlatformViewFactory(StandardMessageCodec.INSTANCE) {
                override fun create(context: Context, viewId: Int, args: Any?): PlatformView {
                    val view = LayoutInflater.from(context).inflate(R.layout.bili_detail_player, null) as BilibiliPlayerView
                    playerView = view
                    intent.getBundleExtra("colors")?.let { colors ->
                        if (colors.containsKey("primary")) view.setAccentColor(colors.getInt("primary"))
                    }
                    view.player = getPlayer()
                    view.enableBilibiliControls(
                        readBrightness = this@BilibiliPhoneActivity::currentBrightness,
                        writeBrightness = { value -> window.attributes = window.attributes.apply { screenBrightness = value } },
                    ) { option ->
                        view.hideController()
                        channel?.invokeMethod("playerOption", option)
                    }
                    view.setDanmaku(danmakuItems, danmakuEnabled)
                    view.setShowMultiWindowTimeBar(true)
                    view.setFullscreenButtonState(fullscreen)
                    view.setFullscreenButtonClickListener { enabled ->
                        fullscreen(enabled)
                        channel?.invokeMethod("fullscreenChanged", enabled)
                    }
                    return object : PlatformView {
                        override fun getView(): View = view
                        override fun dispose() {
                            view.player = null
                            if (playerView === view) playerView = null
                        }
                    }
                }
            })
    }

    private fun getPlayer(): ExoPlayer = player ?: run {
        val network = DefaultHttpDataSource.Factory()
            .setUserAgent(BrowserProfile.desktopUserAgent(WebSettings.getDefaultUserAgent(this)))
            .setDefaultRequestProperties(mapOf("Referer" to "https://www.bilibili.com/"))
            .setConnectTimeoutMs(15_000).setReadTimeoutMs(20_000)
            .setAllowCrossProtocolRedirects(false)
        // No Cookie header or persistent signed URL: media goes directly to the validated CDN.
        ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(network))
            .build().also { created ->
                player = created
                created.setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
                created.setHandleAudioBecomingNoisy(true)
                created.addListener(object : Player.Listener {
                    override fun onEvents(player: Player, events: Player.Events) { playerView?.refreshDanmaku() }
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        channel?.invokeMethod("playbackState", mapOf("selection" to selection,
                            "state" to when (playbackState) {
                                Player.STATE_READY -> "ready"; Player.STATE_BUFFERING -> "buffering"
                                Player.STATE_ENDED -> "ended"; else -> "idle"
                            }))
                    }
                    override fun onPlayerError(error: PlaybackException) {
                        // Exception messages can contain signed URLs. Send only a stable error code.
                        channel?.invokeMethod("playbackState", mapOf("selection" to selection,
                            "state" to "error", "message" to "视频暂时无法播放，可重试或打开官方页",
                            "code" to error.errorCodeName))
                    }
                })
            }
    }

    private fun handle(call: MethodCall, result: MethodChannel.Result) {
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val value: Any? = when (call.method) {
                    "bootstrap" -> {
                        model.library.load()
                        val colors = intent.getBundleExtra("colors")
                        mapOf("schemaVersion" to 1, "dark" to intent.getBooleanExtra("dark", false),
                            "tablet" to (resources.configuration.smallestScreenWidthDp >= 600),
                            "colors" to colors?.keySet()?.associateWith { colors.getInt(it).toLong() and 0xffffffffL }.orEmpty(),
                            "entry" to mapOf("id" to intent.getStringExtra("id").orEmpty(),
                                "title" to intent.getStringExtra("title").orEmpty(),
                                "author" to intent.getStringExtra("author").orEmpty(),
                                "cover" to intent.getStringExtra("cover").orEmpty()))
                    }
                    "select" -> {
                        pending.toList().forEach { it.cancel() }
                        playerView?.resetGestures()
                        playbackGeneration++
                        selection = call.argument<Int>("selection") ?: 0
                        activePart = 1
                        activeItem = null
                        activeBvid = ""; activeCid = 0; qualities = emptyList(); currentQuality = null
                        danmakuJob?.cancel(); danmakuItems = emptyList(); danmakuCid = 0
                        playerView?.setDanmaku(emptyList(), false)
                        player?.stop(); player?.clearMediaItems()
                        true
                    }
                    "detail" -> {
                        val token = call.argument<Int>("selection") ?: 0
                        val data = model.biliDetail.detail(call.argument<String>("id").orEmpty())
                        requireCurrent(token)
                        activeItem = searchItem(data)
                        activeItem?.let { model.library.recordVisit(it) }
                        data + mapOf("library" to libraryFlags())
                    }
                    "related" -> model.biliDetail.related(call.argument<String>("bvid").orEmpty())
                    "comments" -> model.biliDetail.comments(call.argument<Number>("aid")?.toLong() ?: 0,
                        call.argument<Int>("page") ?: 1)
                    "play" -> {
                        val token = call.argument<Int>("selection") ?: 0
                        val bvid = call.argument<String>("bvid").orEmpty()
                        val cid = call.argument<Number>("cid")?.toLong() ?: 0
                        activePart = (call.argument<Int>("part") ?: 1).coerceAtLeast(1)
                        loadPlayback(bvid, cid, 64, token, false)
                    }
                    "speed" -> {
                        val value = call.argument<Number>("value")?.toFloat()
                        if (value !in listOf(.5f, .75f, 1f, 1.25f, 1.5f, 2f)) throw PlatformException(FailureKind.UNSUPPORTED, "播放速度无效")
                        getPlayer().setPlaybackSpeed(value!!)
                        value.toDouble()
                    }
                    "quality" -> {
                        val id = call.argument<Number>("value")?.toInt() ?: 0
                        requireCurrent(call.argument<Int>("selection") ?: -1)
                        if (activeCid <= 0 || qualities.none { (it["id"] as? Number)?.toInt() == id }) {
                            throw PlatformException(FailureKind.UNSUPPORTED, "当前视频未提供此画质")
                        }
                        loadPlayback(activeBvid, activeCid, id, selection, true)
                    }
                    "danmaku" -> {
                        val enabled = call.argument<Boolean>("enabled") == true
                        requireCurrent(call.argument<Int>("selection") ?: -1)
                        if (!enabled) {
                            danmakuEnabled = false; danmakuJob?.cancel(); playerView?.setDanmaku(danmakuItems, false)
                        } else {
                            loadDanmaku(activeCid, selection)
                            danmakuEnabled = true; playerView?.setDanmaku(danmakuItems, true)
                        }
                        mapOf("enabled" to danmakuEnabled, "count" to danmakuItems.size)
                    }
                    "library" -> {
                        val item = activeItem ?: throw PlatformException(FailureKind.PARSE, "请等待视频信息加载")
                        when (call.argument<String>("action")) {
                            "favorite" -> model.library.toggleFavorite(item)
                            "later" -> model.library.toggleLater(item)
                        }
                        libraryFlags()
                    }
                    "share" -> {
                        val item = activeItem ?: throw PlatformException(FailureKind.PARSE, "请等待视频信息加载")
                        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"; putExtra(Intent.EXTRA_TEXT, "${item.title}\n${item.url}")
                        }, "分享视频")); true
                    }
                    "official" -> {
                        val item = activeItem
                        val id = item?.id ?: intent.getStringExtra("id").orEmpty()
                        val base = item?.url ?: "https://www.bilibili.com/video/$id"
                        val url = if (activePart > 1) "$base?p=$activePart" else base
                        val login = call.argument<Boolean>("login") == true
                        officialLauncher.launch(BilibiliOfficialActivity.intent(this@BilibiliPhoneActivity, model, url, login))
                        true
                    }
                    "fullscreen" -> { fullscreen(call.argument<Boolean>("enabled") == true); fullscreen }
                    "close" -> { finish(); true }
                    else -> { result.notImplemented(); return@launch }
                }
                result.success(value)
            } catch (error: CancellationException) {
                result.error("CANCELLED", "请求已取消", null)
                throw error
            } catch (error: PlatformException) {
                result.error(error.kind.name, error.message, null)
            } catch (_: Exception) {
                result.error("NETWORK", "暂时加载失败，请重试", null)
            }
        }
        if (call.method in setOf("detail", "play", "quality", "danmaku", "related", "comments")) {
            pending.add(job)
            job.invokeOnCompletion { pending.remove(job) }
        }
        job.start()
    }

    private fun currentBrightness(): Float {
        val applied = window.attributes.screenBrightness
        if (applied in 0f..1f) return applied
        return (Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f).coerceIn(.05f, 1f)
    }

    private suspend fun loadPlayback(bvid: String, cid: Long, quality: Int, token: Int, preserve: Boolean): Map<String, Any?> {
        val generation = ++playbackGeneration
        val media = model.biliDetail.playback(bvid, cid, quality)
        requireCurrent(token)
        if (generation != playbackGeneration) throw CancellationException("Part changed")
        @Suppress("UNCHECKED_CAST")
        val segments = media["segments"] as? List<Map<String, Any?>> ?: emptyList()
        val items = segments.mapIndexed { index, segment ->
            val url = segment["url"] as? String ?: ""
            if (!BilibiliPhonePolicy.allowedMedia(url)) throw PlatformException(FailureKind.UNSUPPORTED, "播放地址不受支持，请打开官方页")
            MediaItem.Builder().setMediaId("$bvid:$cid:$index").setUri(url).build()
        }
        if (items.isEmpty()) throw PlatformException(FailureKind.UNSUPPORTED, "没有可播放的视频，请打开官方页")
        val current = getPlayer()
        val oldDurations = (0 until current.currentTimeline.windowCount).map {
            current.currentTimeline.getWindow(it, androidx.media3.common.Timeline.Window()).durationMs
        }
        val position = if (preserve) BilibiliSeekGesture.globalPosition(oldDurations, current.currentMediaItemIndex, current.currentPosition) ?: current.currentPosition else 0L
        val newDurations = segments.map { (it["durationMs"] as? Number)?.toLong() ?: -1L }
        val destination = BilibiliSeekGesture.destination(newDurations, position)
        val startIndex = destination?.index ?: if (preserve) current.currentMediaItemIndex.coerceIn(0, items.lastIndex) else 0
        val startPosition = destination?.positionMs ?: if (preserve) current.currentPosition else 0L
        val ready = if (preserve) current.playWhenReady else foreground
        val partChanged = activeCid != cid
        activeBvid = bvid; activeCid = cid
        @Suppress("UNCHECKED_CAST")
        val available = media["qualities"] as? List<Map<String, Any?>> ?: emptyList()
        qualities = available.filter { (it["id"] as? Number)?.toInt() in 1..127 }
        currentQuality = media["quality"] as? Number
        playerView?.resetGestures()
        current.setMediaItems(items, startIndex, startPosition); current.prepare(); current.playWhenReady = ready && foreground
        if (!foreground) resumePlayback = ready || !preserve
        if (partChanged) {
            danmakuJob?.cancel(); danmakuItems = emptyList(); danmakuCid = 0
            playerView?.setDanmaku(emptyList(), false)
            if (danmakuEnabled) danmakuJob = scope.launch {
                try { loadDanmaku(cid, token); playerView?.setDanmaku(danmakuItems, danmakuEnabled) }
                catch (_: PlatformException) { channel?.invokeMethod("danmakuFailure", "弹幕暂时无法加载，可重试") }
            }
        }
        // Display values only. Signed media addresses never leave Android.
        return mapOf("quality" to currentQuality, "qualities" to qualities, "durationMs" to media["durationMs"],
            "speed" to current.playbackParameters.speed.toDouble(), "danmakuEnabled" to danmakuEnabled)
    }

    private suspend fun loadDanmaku(cid: Long, token: Int) {
        if (cid <= 0) throw PlatformException(FailureKind.UNSUPPORTED, "请等待视频加载")
        if (danmakuCid == cid) return
        val items = model.biliDetail.danmaku(cid)
        requireCurrent(token)
        if (cid != activeCid) throw CancellationException("Part changed")
        danmakuItems = items; danmakuCid = cid
    }

    private fun requireCurrent(token: Int) {
        if (token != selection) throw CancellationException("Selection changed")
    }

    private fun searchItem(data: Map<String, Any?>): SearchItem {
        val bvid = (data["bvid"] as? String)?.takeIf { it.isNotBlank() }
            ?: (data["aid"] as? Number)?.let { "av${it.toLong()}" }
            ?: throw PlatformException(FailureKind.PARSE, "视频编号缺失")
        val author = data["author"] as? Map<*, *>
        val stats = data["stats"] as? Map<*, *> ?: emptyMap<Any, Any>()
        val counts = stats.entries.mapNotNull { (key, value) ->
            if (key in listOf("likes", "coins", "favorites", "shares", "comments", "danmaku") && value is Number)
                key.toString() to value.toLong() else null
        }.toMap()
        return SearchItem(bvid, Platform.BILIBILI, data["title"] as? String ?: "视频",
            author?.get("name") as? String ?: "", data["description"] as? String ?: "",
            "https://www.bilibili.com/video/$bvid", data["cover"] as? String ?: "",
            publishedAt = (data["publishedAt"] as? Number)?.toLong(),
            views = (stats["views"] as? Number)?.toLong(), metricCounts = counts)
    }

    private fun libraryFlags(): Map<String, Boolean> {
        val current = activeItem
        val entry = model.library.state.value.entries.firstOrNull {
            it.item.platform == current?.platform && it.item.id == current?.id
        }
        return mapOf("favorite" to (entry?.favorite ?: false), "later" to (entry?.later ?: false))
    }

    private fun fullscreen(enabled: Boolean) {
        if (fullscreen == enabled) return
        if (enabled) orientationBefore = requestedOrientation
        fullscreen = enabled
        if (enabled) {
            // Consume system back before Flutter closes the detail route, including API 35.
            fullscreenBack.remove()
            onBackPressedDispatcher.addCallback(this, fullscreenBack)
        }
        fullscreenBack.isEnabled = enabled
        playerView?.setFullscreenButtonState(enabled)
        requestedOrientation = if (enabled) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else orientationBefore
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (enabled) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onPause() {
        foreground = false
        playerView?.resetGestures()
        resumePlayback = player?.playWhenReady == true
        player?.pause()
        super.onPause()
    }
    override fun onResume() {
        super.onResume()
        foreground = true
        if (resumePlayback) { player?.play(); resumePlayback = false }
    }
    override fun onDestroy() {
        channel?.setMethodCallHandler(null)
        scope.cancel()
        playerView?.player = null
        player?.release(); player = null
        super.onDestroy()
    }
}
