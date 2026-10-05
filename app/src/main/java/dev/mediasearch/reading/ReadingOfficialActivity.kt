package dev.mediasearch.reading

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import dev.mediasearch.SearchViewModel
import dev.mediasearch.core.BrowserProfile
import dev.mediasearch.core.Platform
import dev.mediasearch.ui.CollectionTheme
import dev.mediasearch.ui.PlatformBrowser
import java.lang.ref.WeakReference

/** Returning from official account actions keeps the Flutter reader and scroll position alive. */
class ReadingOfficialActivity : ComponentActivity() {
    companion object {
        private var parentModel = WeakReference<SearchViewModel>(null)
        fun intent(context: Context, model: SearchViewModel, platform: Platform, url: String, login: Boolean): Intent {
            require(platform in setOf(Platform.XHS, Platform.ZHIHU) && BrowserProfile.allowed(platform, url))
            parentModel = WeakReference(model)
            return Intent(context, ReadingOfficialActivity::class.java)
                .putExtra("platform", platform.name).putExtra("url", url).putExtra("login", login)
        }
    }
    private val model by lazy { parentModel.get() ?: ViewModelProvider(this)[SearchViewModel::class.java] }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val platform = runCatching { Platform.valueOf(intent.getStringExtra("platform").orEmpty()) }.getOrNull()
        val url = intent.getStringExtra("url").orEmpty()
        if (platform !in setOf(Platform.XHS, Platform.ZHIHU) || !BrowserProfile.allowed(requireNotNull(platform), url)) { finish(); return }
        setContent { CollectionTheme {
            PlatformBrowser(platform, url, intent.getBooleanExtra("login", false), model,
                onClose = { finish() }, onVerified = { setResult(Activity.RESULT_OK); finish() })
        } }
    }
}
