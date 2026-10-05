package dev.mediasearch.douyin

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.webkit.WebSettings
import android.widget.ProgressBar
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.*
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.*
import androidx.media3.datasource.*
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import dev.mediasearch.R
import dev.mediasearch.BuildConfig
import dev.mediasearch.SearchViewModel
import dev.mediasearch.bilibili.BilibiliPlayerView
import dev.mediasearch.core.*
import io.flutter.embedding.android.FlutterFragmentActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.StandardMessageCodec
import io.flutter.plugin.platform.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.lang.ref.WeakReference

/** A single player and on-demand Flutter route shared by phone and tablet video details. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class DouyinVideoActivity : FlutterFragmentActivity() {
    companion object {
        private var parentModel = WeakReference<SearchViewModel>(null)
        fun intent(context: Context, model: SearchViewModel, item: SearchItem, items: List<SearchItem>,
                   colors: Map<String, Int>, dark: Boolean): Intent {
            require(DouyinVideoPolicy.useNativeDetail(item))
            parentModel = WeakReference(model)
            val entries = (items.filter(DouyinVideoPolicy::useNativeDetail).take(39) + item).distinctBy { it.id }
            return Intent(context, DouyinVideoActivity::class.java).apply {
                putExtra("id", item.id)
                putExtra("queue", JSONArray(entries.map { entry -> JSONObject().put("id", entry.id)
                    .put("title", entry.title.take(500)).put("author", entry.author.take(200))
                    .put("cover", DouyinVideoPolicy.image(entry.thumbnailUrl).orEmpty()) }).toString())
                putExtra("dark", dark)
                putExtra("colors", Bundle().apply { colors.forEach { (key, value) -> putInt(key, value) } })
            }
        }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val model by lazy { parentModel.get() ?: ViewModelProvider(this)[SearchViewModel::class.java] }
    private val client by lazy { DouyinDetailClient(this) }
    private val queue by lazy {
        val rows = runCatching { JSONArray(intent.getStringExtra("queue")) }.getOrDefault(JSONArray())
        (0 until rows.length()).mapNotNull { index ->
            val row = rows.optJSONObject(index) ?: return@mapNotNull null
            val id = row.optString("id")
            val item = SearchItem(id, Platform.DOUYIN, row.optString("title"), row.optString("author"), "",
                "https://www.douyin.com/video/$id", row.optString("cover"))
            item.takeIf(DouyinVideoPolicy::useNativeDetail)
        }.take(40).distinctBy { it.id }
    }
    private var channel: MethodChannel? = null
    private var player: ExoPlayer? = null
    private var playerView: BilibiliPlayerView? = null
    private var currentId = ""
    private var playingId = ""
    private var active: DouyinVideoDetail? = null
    private var selection = 0
    private var playbackGeneration = 0
    private var shortMode = false
    private var fullscreen = false
    private var foreground = false
    private var resumePlayback = false
    private var previousOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    private val fullscreenBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            setFullscreen(false)
            channel?.invokeMethod("fullscreenChanged", false)
        }
    }
    private val pending = mutableSetOf<Job>()
    private data class Cached(val time: Long, val data: DouyinVideoDetail)
    private val cache = LinkedHashMap<String, Cached>()
    private val officialLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { outcome ->
        cache.remove(currentId)
        // Returning from a verification page is a reason to re-read, not proof of authentication.
        channel?.invokeMethod(if (outcome.resultCode == Activity.RESULT_OK) "officialVerified" else "officialReturned", null)
    }

    override fun getInitialRoute() = "/douyin"
    override fun onCreate(savedInstanceState: Bundle?) {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this, fullscreenBack)
        updateSystemBarAppearance()
    }
    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        channel = MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "openscope/douyin_detail/v1")
        channel?.setMethodCallHandler(::handle)
        flutterEngine.platformViewsController.registry.registerViewFactory("openscope/douyin_player",
            object : PlatformViewFactory(StandardMessageCodec.INSTANCE) {
                override fun create(context: Context, viewId: Int, args: Any?): PlatformView {
                    val view = LayoutInflater.from(context).inflate(R.layout.bili_native_player, null) as BilibiliPlayerView
                    playerView?.player = null
                    playerView = view
                    view.findViewById<ProgressBar>(androidx.media3.ui.R.id.exo_buffering)?.indeterminateTintList =
                        ColorStateList.valueOf(Color.WHITE)
                    intent.getBundleExtra("colors")?.let { if (it.containsKey("primary")) view.setAccentColor(it.getInt("primary")) }
                    view.player = getPlayer()
                    view.setShortVideoMode(shortMode)
                    fun notifyControls(visible: Boolean) {
                        if (playerView === view) channel?.invokeMethod("controlsVisibility",
                            mapOf("selection" to selection, "visible" to visible))
                    }
                    view.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
                        notifyControls(visibility == View.VISIBLE)
                    })
                    view.post { notifyControls(view.isControllerFullyVisible) }
                    view.onVerticalSwipe = { direction ->
                        if (shortMode) channel?.invokeMethod("verticalSwipe", mapOf("selection" to selection, "direction" to direction))
                    }
                    view.setFullscreenButtonState(fullscreen)
                    view.setFullscreenButtonClickListener { enabled ->
                        setFullscreen(enabled); channel?.invokeMethod("fullscreenChanged", enabled)
                    }
                    return object : PlatformView {
                        override fun getView(): View = view
                        override fun dispose() {
                            view.setControllerVisibilityListener(null as PlayerView.ControllerVisibilityListener?)
                            view.onVerticalSwipe = null; view.player = null
                            if (playerView === view) playerView = null
                        }
                    }
                }
            })
    }
    private fun getPlayer(): ExoPlayer = player ?: run {
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(BrowserProfile.desktopUserAgent(WebSettings.getDefaultUserAgent(this)))
            .setDefaultRequestProperties(mapOf("Referer" to "https://www.douyin.com/"))
            .setConnectTimeoutMs(15_000).setReadTimeoutMs(20_000).setAllowCrossProtocolRedirects(false)
        val network = DataSource.Factory { SafeVideoSource(http.createDataSource()) }
        ExoPlayer.Builder(this).setMediaSourceFactory(DefaultMediaSourceFactory(network)).build().also { created ->
            player = created
            created.setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            created.setHandleAudioBecomingNoisy(true)
            created.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    if (created.currentMediaItem?.mediaId != currentId) return
                    channel?.invokeMethod("playbackState", mapOf("selection" to selection, "state" to when (state) {
                        Player.STATE_READY -> "ready"; Player.STATE_BUFFERING -> "buffering"; Player.STATE_ENDED -> "ended"; else -> "idle"
                    }))
                }
                override fun onPlayerError(error: PlaybackException) {
                    if (created.currentMediaItem?.mediaId != currentId) return
                    cache.remove(currentId)
                    channel?.invokeMethod("playbackState", mapOf("selection" to selection, "state" to "error",
                        "message" to "视频暂时无法播放，可重试或打开官方页", "code" to error.errorCodeName))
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
                        fun public(item: SearchItem) = mapOf("id" to item.id, "title" to item.title, "author" to item.author, "cover" to item.thumbnailUrl)
                        val entry = queue.firstOrNull { it.id == intent.getStringExtra("id") }
                            ?: throw PlatformException(FailureKind.PARSE, "视频链接无效")
                        mapOf("schemaVersion" to 1, "dark" to intent.getBooleanExtra("dark", false),
                            "colors" to colors?.keySet()?.associateWith { colors.getInt(it).toLong() and 0xffffffffL }.orEmpty(),
                            "entry" to public(entry), "queue" to queue.map(::public))
                    }
                    "select" -> {
                        val id = call.argument<String>("id").orEmpty()
                        requireEntry(id)
                        pending.toList().forEach { it.cancel() }
                        playerView?.resetGestures(); playbackGeneration++
                        selection = call.argument<Int>("selection") ?: 0
                        currentId = id; active = null; playingId = ""; resumePlayback = false
                        player?.stop(); player?.clearMediaItems()
                        true
                    }
                    "detail" -> {
                        val token = call.argument<Int>("selection") ?: 0
                        val id = call.argument<String>("id").orEmpty()
                        requireCurrent(id, token)
                        val cached = cache[id]?.takeIf { SystemClock.elapsedRealtime() - it.time < 90_000 && call.argument<Boolean>("refresh") != true }
                        val detail = cached?.data ?: client.detail(requireEntry(id))
                        requireCurrent(id, token)
                        active = detail; cache[id] = Cached(SystemClock.elapsedRealtime(), detail)
                        while (cache.size > 6) cache.remove(cache.keys.first())
                        model.library.recordVisit(detail.item)
                        detail.toMap() + mapOf("library" to flags())
                    }
                    "play" -> {
                        val id = call.argument<String>("id").orEmpty()
                        val token = call.argument<Int>("selection") ?: 0
                        requireCurrent(id, token)
                        val detail = active?.takeIf { it.item.id == id }
                            ?: throw PlatformException(FailureKind.PARSE, "请等待视频详情加载")
                        shortMode = call.argument<Boolean>("shortMode") == true
                        updateSystemBarAppearance()
                        playerView?.setShortVideoMode(shortMode)
                        val current = getPlayer()
                        current.repeatMode = if (shortMode) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                        if (playingId != id || current.mediaItemCount == 0 || current.playerError != null) {
                            val generation = ++playbackGeneration
                            val url = detail.media.firstOrNull()?.let(DouyinVideoPolicy::media)
                                ?: throw PlatformException(FailureKind.UNSUPPORTED, detail.notice ?: "请在官方页继续观看")
                            requireCurrent(id, token)
                            if (generation != playbackGeneration) throw CancellationException("Playback changed")
                            current.setMediaItem(MediaItem.Builder().setMediaId(id).setUri(url).build())
                            current.prepare(); playingId = id
                            current.playWhenReady = foreground
                            if (!foreground) resumePlayback = true
                        }
                        // A mode-only call keeps the existing media and may not emit
                        // another player state event. Return its current state explicitly.
                        mapOf("durationMs" to detail.durationMs, "state" to when (current.playbackState) {
                            Player.STATE_READY -> "ready"; Player.STATE_BUFFERING -> "buffering"
                            Player.STATE_ENDED -> "ended"; else -> "idle"
                        })
                    }
                    "library" -> {
                        val item = active?.item ?: throw PlatformException(FailureKind.PARSE, "请等待视频详情加载")
                        when (call.argument<String>("action")) {
                            "favorite" -> model.library.toggleFavorite(item); "later" -> model.library.toggleLater(item)
                        }
                        flags()
                    }
                    "share" -> {
                        val item = active?.item ?: requireEntry(currentId)
                        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"; putExtra(Intent.EXTRA_TEXT, "${item.title}\n${item.url}")
                        }, "分享视频")); true
                    }
                    "official" -> {
                        val id = currentId.ifEmpty { intent.getStringExtra("id").orEmpty() }
                        val item = requireEntry(id)
                        officialLauncher.launch(DouyinOfficialActivity.intent(this@DouyinVideoActivity, model, item.url,
                            call.argument<Boolean>("login") == true)); true
                    }
                    "fullscreen" -> { setFullscreen(call.argument<Boolean>("enabled") == true); fullscreen }
                    "close" -> { finish(); true }
                    else -> { result.notImplemented(); return@launch }
                }
                result.success(value)
            } catch (e: CancellationException) { result.error("CANCELLED", "请求已取消", null) }
            catch (e: PlatformException) { result.error(e.kind.name, e.message, null) }
            catch (e: Exception) {
                if (BuildConfig.DEBUG) Log.w("OpenScopeDouyin", "${call.method}: ${e.javaClass.simpleName}; " +
                    e.stackTrace.take(5).joinToString { "${it.className}.${it.methodName}:${it.lineNumber}" })
                result.error("NETWORK", "暂时加载失败，请重试或打开官方页", null)
            }
        }
        if (call.method in setOf("detail", "play")) { pending.add(job); job.invokeOnCompletion { pending.remove(job) } }
        job.start()
    }
    private fun requireEntry(id: String): SearchItem = queue.firstOrNull { it.id == id }
        ?: throw PlatformException(FailureKind.PARSE, "此视频不在当前观看列表中")
    private fun requireCurrent(id: String, token: Int) {
        if (id != currentId || token != selection) throw CancellationException("Video changed")
    }
    private fun flags(): Map<String, Boolean> {
        val entry = model.library.state.value.entries.firstOrNull { it.item.platform == Platform.DOUYIN && it.item.id == currentId }
        return mapOf("favorite" to (entry?.favorite ?: false), "later" to (entry?.later ?: false))
    }
    private fun setFullscreen(enabled: Boolean) {
        if (enabled == fullscreen) return
        if (enabled) previousOrientation = requestedOrientation
        fullscreen = enabled
        if (enabled) {
            // Register last after Flutter's fragment has attached so fullscreen
            // consumes system back before the route/Activity can be closed.
            fullscreenBack.remove()
            onBackPressedDispatcher.addCallback(this, fullscreenBack)
        }
        fullscreenBack.isEnabled = enabled
        playerView?.setFullscreenButtonState(enabled)
        requestedOrientation = if (enabled) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else previousOrientation
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (enabled) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
        }
        updateSystemBarAppearance()
    }
    private fun updateSystemBarAppearance() {
        val light = !intent.getBooleanExtra("dark", false) && !shortMode && !fullscreen
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = light
            isAppearanceLightNavigationBars = light
        }
    }
    override fun onPause() {
        foreground = false; playerView?.resetGestures(); resumePlayback = player?.playWhenReady == true
        player?.pause(); super.onPause()
    }
    override fun onResume() {
        super.onResume(); foreground = true; updateSystemBarAppearance()
        if (resumePlayback) { player?.play(); resumePlayback = false }
    }
    override fun onDestroy() {
        playbackGeneration++; scope.cancel(); client.close(); cache.clear()
        channel?.setMethodCallHandler(null); channel = null
        playerView?.setControllerVisibilityListener(null as PlayerView.ControllerVisibilityListener?)
        playerView?.onVerticalSwipe = null; playerView?.player = null
        player?.release(); player = null
        super.onDestroy()
    }

    /** Initial and redirected media stay HTTPS on the platform's observed CDN; no account headers. */
    private class SafeVideoSource(private val delegate: DataSource) : DataSource {
        override fun addTransferListener(listener: TransferListener) = delegate.addTransferListener(listener)
        override fun open(spec: DataSpec): Long {
            if (DouyinVideoPolicy.media(spec.uri.toString()) == null) throw IOException("Unsupported video origin")
            val size = delegate.open(spec)
            if (DouyinVideoPolicy.media(delegate.uri?.toString().orEmpty()) == null) { delegate.close(); throw IOException("Unsupported redirected video origin") }
            return size
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int) = delegate.read(buffer, offset, length)
        override fun getUri() = delegate.uri
        override fun getResponseHeaders() = delegate.responseHeaders
        override fun close() = delegate.close()
    }
}
