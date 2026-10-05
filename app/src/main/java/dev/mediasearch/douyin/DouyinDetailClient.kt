package dev.mediasearch.douyin

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.net.http.SslError
import android.webkit.*
import androidx.webkit.*
import dev.mediasearch.core.*
import dev.mediasearch.session.evaluatePage
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import org.json.JSONTokener

/** Read one official video with the local session; destroy the extraction page before playback. */
class DouyinDetailClient(private val context: Context) {
    private val lock = Mutex()
    private var view: WebView? = null
    private var failure: PlatformException? = null

    suspend fun detail(item: SearchItem): DouyinVideoDetail = lock.withLock {
        if (!DouyinVideoPolicy.useNativeDetail(item)) throw PlatformException(FailureKind.UNSUPPORTED, "请在官方页查看此内容")
        withContext(Dispatchers.Main) {
            try {
                withTimeout(45_000) {
                    failure = null
                    val script = withContext(Dispatchers.IO) {
                        context.assets.open("browser/douyin-video-detail.js").bufferedReader().use { it.readText() }
                    }
                    view = create()
                    attach(checkNotNull(view))
                    view!!.loadUrl(item.url)
                    while (true) {
                        failure?.let { throw it }
                        val web = view ?: throw PlatformException(FailureKind.NETWORK, "视频读取已结束")
                        // Modern video pages can keep optional resources pending after usable
                        // detail DOM exists. The extractor validates the committed route,
                        // canonical ID and current player; do not wait for window.load.
                        if (DouyinVideoPolicy.videoId(web.url.orEmpty()) == item.id) {
                            val raw = JSONTokener(evaluatePage(web, script)).nextValue()
                            val data = if (raw is String) JSONObject(raw) else raw as? JSONObject ?: JSONObject()
                            if (data.optBoolean("challenge")) throw PlatformException(FailureKind.CHALLENGE, "请在抖音官方页完成验证，再返回重试")
                            if (data.optBoolean("complete")) return@withTimeout withContext(Dispatchers.Default) { DouyinVideoParser.parse(data, item) }
                            if (data.optBoolean("loginVisible")) throw PlatformException(FailureKind.LOGIN_REQUIRED, "请在抖音官方页登录，再返回重试")
                        }
                        delay(450)
                    }
                    @Suppress("UNREACHABLE_CODE") error("unreachable")
                }
            } catch (_: TimeoutCancellationException) {
                throw PlatformException(FailureKind.NETWORK, "抖音详情加载超时，可重试或打开官方页")
            } finally { close() }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun create() = WebView(context).apply {
        settings.javaScriptEnabled = true; settings.domStorageEnabled = true
        settings.userAgentString = BrowserProfile.desktopUserAgent(WebSettings.getDefaultUserAgent(context))
        if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
            val version = Regex("Chrome/([0-9.]+)").find(settings.userAgentString)?.groupValues?.get(1)
            val metadata = UserAgentMetadata.Builder().setMobile(false).setPlatform("Linux").setPlatformVersion("")
                .setArchitecture("x86").setBitness(64).setModel("").setWow64(false)
            if (version != null) metadata.setFullVersion(version).setBrandVersionList(listOf("Chromium", "Google Chrome").map { brand ->
                UserAgentMetadata.BrandVersion.Builder().setBrand(brand).setMajorVersion(version.substringBefore('.')).setFullVersion(version).build()
            })
            WebSettingsCompat.setUserAgentMetadata(settings, metadata.build())
        }
        settings.useWideViewPort = true; settings.loadWithOverviewMode = true
        settings.allowFileAccess = false; settings.allowContentAccess = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.mediaPlaybackRequiresUserGesture = true
        layoutParams = android.view.ViewGroup.LayoutParams(-1, -1)
        measure(android.view.View.MeasureSpec.makeMeasureSpec(1200, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(900, android.view.View.MeasureSpec.EXACTLY))
        layout(0, 0, 1200, 900)
        CookieManager.getInstance().setAcceptCookie(true)
        webChromeClient = WebChromeClient()
        val capture = context.assets.open("browser/douyin-detail-response.js").bufferedReader().use { it.readText() }
        val documentStart = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        if (documentStart) {
            WebViewCompat.addDocumentStartJavaScript(this, context.assets.open("browser/desktop-viewport.js").bufferedReader().use { it.readText() },
                setOf("https://www.douyin.com"))
            // Observe only the page's own matching public detail response. No extra
            // request, signer, credentials bridge or dependence on web playback.
            WebViewCompat.addDocumentStartJavaScript(this, capture, setOf("https://www.douyin.com"))
        }
        webViewClient = object : WebViewClient() {
            override fun onPageStarted(v: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                if (!documentStart && DouyinVideoPolicy.videoId(url.orEmpty()) != null) v.evaluateJavascript(capture, null)
            }
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                if (!r.isForMainFrame) return r.url.scheme != "https"
                val target = BrowserProfile.secureNavigationUrl(Platform.DOUYIN, r.url.toString())
                if (target == null) { failure = PlatformException(FailureKind.CHALLENGE, "请在抖音官方页继续验证"); return true }
                if (target != r.url.toString()) { v.loadUrl(target); return true }
                return false
            }
            override fun onReceivedSslError(v: WebView, h: SslErrorHandler, e: SslError) {
                h.cancel(); failure = PlatformException(FailureKind.NETWORK, "视频页面证书验证失败")
            }
            override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) {
                if (r.isForMainFrame) failure = PlatformException(FailureKind.NETWORK, "视频页面加载失败")
            }
            override fun onReceivedHttpError(v: WebView, r: WebResourceRequest, response: WebResourceResponse) {
                if (r.isForMainFrame) failure = PlatformException(when (response.statusCode) {
                    429 -> FailureKind.RATE_LIMITED; 401 -> FailureKind.LOGIN_REQUIRED; 403 -> FailureKind.CHALLENGE; else -> FailureKind.NETWORK
                }, "视频页面暂不可用，请稍后重试")
            }
            override fun onRenderProcessGone(v: WebView, detail: RenderProcessGoneDetail): Boolean {
                failure = PlatformException(FailureKind.NETWORK, "视频页面进程已结束，请重新打开")
                (v.parent as? ViewGroup)?.removeView(v)
                v.destroy(); if (view === v) view = null
                return true
            }
        }
    }
    private fun attach(web: WebView) {
        val content = (context as? Activity)?.findViewById<FrameLayout>(android.R.id.content) ?: return
        // Attach behind the opaque Flutter page for real window lifecycle/visibility.
        // This extraction view has no user hit target or accessibility subtree and is
        // removed before Media3 starts; it never grants scripts a native bridge.
        web.alpha = 1f
        web.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        web.isFocusable = false
        web.isFocusableInTouchMode = false
        content.addView(web, 0, FrameLayout.LayoutParams(1200, 900))
    }
    fun close() {
        view?.let { web -> web.stopLoading(); (web.parent as? ViewGroup)?.removeView(web); web.destroy() }
        view = null
    }
}
