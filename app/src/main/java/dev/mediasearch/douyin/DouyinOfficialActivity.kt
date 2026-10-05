package dev.mediasearch.douyin

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import dev.mediasearch.SearchViewModel
import dev.mediasearch.core.Platform
import dev.mediasearch.ui.CollectionTheme
import dev.mediasearch.ui.PlatformBrowser
import java.lang.ref.WeakReference

/** Official verification and account actions preserve the native video's activity. */
class DouyinOfficialActivity : ComponentActivity() {
    companion object {
        private var parentModel = WeakReference<SearchViewModel>(null)
        fun intent(context: Context, model: SearchViewModel, url: String, login: Boolean): Intent {
            require(DouyinVideoPolicy.videoId(url) != null)
            parentModel = WeakReference(model)
            return Intent(context, DouyinOfficialActivity::class.java).putExtra("url", url).putExtra("login", login)
        }
    }
    private val model by lazy { parentModel.get() ?: ViewModelProvider(this)[SearchViewModel::class.java] }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState); enableEdgeToEdge()
        val url = intent.getStringExtra("url").orEmpty()
        if (DouyinVideoPolicy.videoId(url) == null) { finish(); return }
        setContent { CollectionTheme { PlatformBrowser(Platform.DOUYIN, url, intent.getBooleanExtra("login", false), model,
            onClose = { finish() }, onVerified = { setResult(Activity.RESULT_OK); finish() }) } }
    }
}
