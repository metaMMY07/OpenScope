package dev.mediasearch.xhs

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.http.SslError
import android.webkit.*
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import dev.mediasearch.core.*
import dev.mediasearch.reading.ReadingDetail
import dev.mediasearch.reading.ReadingPolicy
import dev.mediasearch.session.evaluatePage
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One transient official-page reader, destroyed before returning inert content to Flutter. */
class XhsDetailClient(private val context: Context) {
    private val lock = Mutex()
    private var view: WebView? = null
    private var loaded = false
    private var failure: PlatformException? = null

    suspend fun detail(item: SearchItem): ReadingDetail = lock.withLock {
        val ref = ReadingPolicy.reference(item)
        if (ref?.platform != Platform.XHS) throw PlatformException(FailureKind.UNSUPPORTED, "请在官方页查看此内容")
        withContext(Dispatchers.Main) {
            try {
                withTimeout(18_000) {
                    loaded = false; failure = null
                    val script = withContext(Dispatchers.IO) {
                        context.assets.open("browser/xhs-note-detail.js").bufferedReader().use { it.readText() }
                    }
                    view = create()
                    view!!.loadUrl(item.url)
                    while (true) {
                        failure?.let { throw it }
                        val web = view ?: throw PlatformException(FailureKind.NETWORK, "笔记读取已结束")
                        if (loaded) {
                            val data = XhsPageClient.decode(evaluatePage(web, script))
                            if (data.optBoolean("challenge")) throw PlatformException(FailureKind.CHALLENGE, "请在官方页完成小红书验证，再返回重试")
                            if (data.optBoolean("complete")) {
                                return@withTimeout withContext(Dispatchers.Default) { XhsNoteParser.parse(data, item) }
                            }
                            if (data.optBoolean("loginVisible")) throw PlatformException(FailureKind.LOGIN_REQUIRED, "请在官方页登录小红书，再返回重试")
                        }
                        delay(400)
                    }
                    @Suppress("UNREACHABLE_CODE") error("unreachable")
                }
            } catch (_: TimeoutCancellationException) {
                throw PlatformException(FailureKind.NETWORK, "笔记加载超时，可重试或打开官方页")
            } finally { close() }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun create() = WebView(context).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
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
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.mediaPlaybackRequiresUserGesture = true
        // A stable desktop viewport is used only during extraction; no visible webpage remains.
        measure(android.view.View.MeasureSpec.makeMeasureSpec(1200, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(900, android.view.View.MeasureSpec.EXACTLY))
        layout(0, 0, 1200, 900)
        CookieManager.getInstance().setAcceptCookie(true)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            val source = context.assets.open("browser/desktop-viewport.js").bufferedReader().use { it.readText() }
            WebViewCompat.addDocumentStartJavaScript(this, source, setOf("https://www.xiaohongshu.com"))
        }
        webViewClient = object : WebViewClient() {
            override fun onPageStarted(v: WebView, url: String?, icon: Bitmap?) { loaded = false }
            override fun onPageFinished(v: WebView, url: String?) { loaded = true }
            override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame) return request.url.scheme != "https"
                val secure = BrowserProfile.secureNavigationUrl(Platform.XHS, request.url.toString())
                if (secure == null) {
                    failure = PlatformException(FailureKind.CHALLENGE, "小红书要求在官方页继续验证")
                    return true
                }
                if (secure != request.url.toString()) { v.loadUrl(secure); return true }
                return false
            }
            override fun onReceivedSslError(v: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel(); failure = PlatformException(FailureKind.NETWORK, "笔记页面证书验证失败")
            }
            override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) {
                if (r.isForMainFrame) failure = PlatformException(FailureKind.NETWORK, "笔记页面加载失败")
            }
            override fun onReceivedHttpError(v: WebView, r: WebResourceRequest, response: WebResourceResponse) {
                if (r.isForMainFrame) failure = PlatformException(
                    when (response.statusCode) { 429 -> FailureKind.RATE_LIMITED; 401 -> FailureKind.LOGIN_REQUIRED; 403 -> FailureKind.CHALLENGE; else -> FailureKind.NETWORK },
                    "笔记页面暂不可用，请稍后重试")
            }
            override fun onRenderProcessGone(v: WebView, detail: RenderProcessGoneDetail): Boolean {
                failure = PlatformException(FailureKind.NETWORK, "笔记页面进程已结束，可重新打开")
                v.destroy(); if (view === v) view = null
                return true
            }
        }
    }

    fun close() { view?.stopLoading(); view?.destroy(); view = null }
}
