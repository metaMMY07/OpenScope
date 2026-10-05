package dev.mediasearch.reading

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.webkit.WebSettings
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.ViewModelProvider
import dev.mediasearch.SearchViewModel
import dev.mediasearch.core.*
import dev.mediasearch.ui.BrowserImageSaver
import dev.mediasearch.xhs.XhsDetailClient
import io.flutter.embedding.android.FlutterFragmentActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import kotlinx.coroutines.*
import java.lang.ref.WeakReference

/** Structured phone/tablet reader; the transient XHS extraction WebView is released afterwards. */
class ReadingPhoneActivity : FlutterFragmentActivity() {
    companion object {
        private var parentModel = WeakReference<SearchViewModel>(null)
        private data class Cached(val time: Long, val detail: ReadingDetail)
        private val cache = LinkedHashMap<String, Cached>()
        fun intent(context: Context, model: SearchViewModel, item: SearchItem,
                   colors: Map<String, Int>, dark: Boolean): Intent {
            require(ReadingPolicy.reference(item) != null)
            parentModel = WeakReference(model)
            return Intent(context, ReadingPhoneActivity::class.java).apply {
                putExtra("platform", item.platform.name); putExtra("id", item.id)
                putExtra("url", item.url); putExtra("title", item.title); putExtra("author", item.author)
                putExtra("cover", item.thumbnailUrl); putExtra("dark", dark)
                putExtra("colors", Bundle().apply { colors.forEach { (k, v) -> putInt(k, v) } })
            }
        }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val model by lazy { parentModel.get() ?: ViewModelProvider(this)[SearchViewModel::class.java] }
    private val xhs by lazy { XhsDetailClient(this) }
    private val initial by lazy {
        SearchItem(intent.getStringExtra("id").orEmpty(), Platform.valueOf(intent.getStringExtra("platform").orEmpty()),
            intent.getStringExtra("title").orEmpty(), intent.getStringExtra("author").orEmpty(), "",
            intent.getStringExtra("url").orEmpty(), intent.getStringExtra("cover").orEmpty())
    }
    private var active: ReadingDetail? = null
    private var channel: MethodChannel? = null
    private var loading: Job? = null
    private var request = 0
    private var saving = false
    private val commentParents = mutableSetOf<String>()
    private val officialLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            cache.remove(initial.url)
            channel?.invokeMethod("officialVerified", null)
        }
    }
    override fun getInitialRoute() = "/reading"
    override fun onCreate(savedInstanceState: Bundle?) {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        super.onCreate(savedInstanceState)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !intent.getBooleanExtra("dark", false)
            isAppearanceLightNavigationBars = !intent.getBooleanExtra("dark", false)
        }
    }
    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        channel = MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "openscope/reading/v1")
        channel?.setMethodCallHandler(::handle)
    }
    private fun handle(call: MethodCall, result: MethodChannel.Result) {
        if (call.method == "detail") loading?.cancel()
        val token = if (call.method == "detail") ++request else request
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val value: Any? = when (call.method) {
                    "bootstrap" -> {
                        require(ReadingPolicy.reference(initial) != null)
                        model.library.load()
                        val colors = intent.getBundleExtra("colors")
                        mapOf("schemaVersion" to 1, "dark" to intent.getBooleanExtra("dark", false),
                            "tablet" to (resources.configuration.smallestScreenWidthDp >= 600),
                            "colors" to colors?.keySet()?.associateWith { colors.getInt(it).toLong() and 0xffffffffL }.orEmpty(),
                            "entry" to mapOf("id" to initial.id, "platform" to initial.platform.name,
                                "title" to initial.title, "author" to initial.author))
                    }
                    "detail" -> {
                        commentParents.clear()
                        val cached = cache[initial.url]?.takeIf { SystemClock.elapsedRealtime() - it.time < 120_000 && call.argument<Boolean>("refresh") != true }
                        val data = cached?.detail ?: withTimeout(22_000) {
                            if (initial.platform == Platform.XHS) xhs.detail(initial) else model.zhihuDetail.detail(initial)
                        }
                        if (token != request) throw CancellationException("Request changed")
                        active = data
                        cache[initial.url] = Cached(SystemClock.elapsedRealtime(), data)
                        while (cache.size > 6) cache.remove(cache.keys.first())
                        model.library.recordVisit(data.item)
                        data.toMap() + mapOf("library" to flags())
                    }
                    "library" -> {
                        val item = active?.item ?: throw PlatformException(FailureKind.PARSE, "请等待正文加载")
                        when (call.argument<String>("action")) {
                            "favorite" -> model.library.toggleFavorite(item)
                            "later" -> model.library.toggleLater(item)
                        }
                        flags()
                    }
                    "comments" -> {
                        val data = active ?: throw PlatformException(FailureKind.PARSE, "请等待正文加载")
                        val parent = call.argument<String>("parentId")
                        if (parent != null && parent !in commentParents) {
                            throw PlatformException(FailureKind.UNSUPPORTED, "评论不属于当前列表")
                        }
                        val page = withTimeout(18_000) {
                            model.zhihuComments.comments(data.item, call.argument<String>("cursor").orEmpty(), parent)
                        }
                        if (token != request) throw CancellationException("Request changed")
                        if (parent == null) (page["items"] as? List<*>)?.forEach {
                            (it as? Map<*, *>)?.get("id")?.toString()?.let(commentParents::add)
                        }
                        page
                    }
                    "saveImage" -> {
                        if (saving) throw PlatformException(FailureKind.UNSUPPORTED, "图片正在保存")
                        val url = call.argument<String>("url").orEmpty()
                        val data = active ?: throw PlatformException(FailureKind.PARSE, "请等待图片加载")
                        if (data.images.none { it.url == url } && data.blocks.none { it.type == "image" && it.url == url }) {
                            throw PlatformException(FailureKind.UNSUPPORTED, "图片不属于当前内容")
                        }
                        val safe = ReadingPolicy.image(url, initial.platform) ?: throw PlatformException(FailureKind.UNSUPPORTED, "图片来源不受支持")
                        saving = true
                        try {
                            BrowserImageSaver.saveHttpImage(this@ReadingPhoneActivity, safe,
                                WebSettings.getDefaultUserAgent(this@ReadingPhoneActivity), null, initial.platform)
                            true
                        } finally { saving = false }
                    }
                    "share" -> {
                        val item = active?.item ?: initial
                        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"; putExtra(Intent.EXTRA_TEXT, "${item.title}\n${item.url}")
                        }, "分享内容")); true
                    }
                    "official" -> {
                        val url = call.argument<String>("url") ?: initial.url
                        if (!BrowserProfile.allowed(initial.platform, url)) throw PlatformException(FailureKind.UNSUPPORTED, "此链接请在官方页查看")
                        officialLauncher.launch(ReadingOfficialActivity.intent(this@ReadingPhoneActivity, model,
                            initial.platform, url, call.argument<Boolean>("login") == true)); true
                    }
                    "close" -> { finish(); true }
                    else -> { result.notImplemented(); return@launch }
                }
                result.success(value)
            } catch (cancelled: TimeoutCancellationException) {
                result.error("NETWORK", "正文加载超时，可重试或打开官方页", null)
            } catch (cancelled: CancellationException) {
                result.error("CANCELLED", "请求已取消", null)
            } catch (known: PlatformException) {
                result.error(known.kind.name, known.message, null)
            } catch (_: Exception) {
                result.error("NETWORK", if (call.method == "saveImage") "图片暂时保存失败，请稍后重试" else "正文暂时无法加载，可重试或打开官方页", null)
            }
        }
        if (call.method == "detail") loading = job
        job.start()
    }
    private fun flags(): Map<String, Boolean> {
        val item = active?.item ?: initial
        val entry = model.library.state.value.entries.firstOrNull { it.item.platform == item.platform && it.item.id == item.id }
        return mapOf("favorite" to (entry?.favorite ?: false), "later" to (entry?.later ?: false))
    }
    override fun onDestroy() {
        request++; scope.cancel(); xhs.close()
        channel?.setMethodCallHandler(null); channel = null
        super.onDestroy()
    }
}
