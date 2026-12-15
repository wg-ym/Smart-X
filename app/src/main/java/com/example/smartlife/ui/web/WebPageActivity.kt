package com.example.smartlife.ui.web

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.smartlife.ui.components.TitleBar
import com.example.smartlife.ui.theme.SmartLifeTheme

/**
 * 打开学习通里的一个页面（作业详情、课程首页等）。
 *
 * 为什么不用系统浏览器：这些地址依赖 `.chaoxing.com` 域下的登录 Cookie 和页面算出来的
 * `enc`/`openc` 参数，丢到外部浏览器里就是「无权限的操作」。用进程内的 WebView 打开，
 * CookieManager 里的登录态是共享的，行为和 App 内其它网页一致。
 */
class WebPageActivity : ComponentActivity() {

    private var webView: WebView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent.getStringExtra(EXTRA_URL).orEmpty()
        if (url.isBlank()) {
            finish()
            return
        }
        setContent {
            SmartLifeTheme {
                WebPageScreen(
                    title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "学习通" },
                    url = url,
                    onBack = { finish() },
                    onCreateWebView = ::createWebView
                )
            }
        }
    }

    override fun onDestroy() {
        webView?.let { view ->
            view.stopLoading()
            (view.parent as? ViewGroup)?.removeView(view)
            view.destroy()
        }
        webView = null
        super.onDestroy()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(context: Context): WebView {
        val view = WebView(context)
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(view, true)
        }
        webView = view
        return view
    }

    companion object {
        private const val EXTRA_URL = "url"
        private const val EXTRA_TITLE = "title"

        fun intent(context: Context, url: String, title: String = ""): Intent =
            Intent(context, WebPageActivity::class.java)
                .putExtra(EXTRA_URL, url)
                .putExtra(EXTRA_TITLE, title)
    }
}

@Composable
private fun WebPageScreen(
    title: String,
    url: String,
    onBack: () -> Unit,
    onCreateWebView: (Context) -> WebView
) {
    // 加载进度条只在真正加载时出现，否则静止页面会一直挂一条线在顶上。
    // 必须 remember：写成裸 mutableStateOf 每次重组都会重建为 true，进度条就再也消不掉。
    var loading by remember { mutableStateOf(true) }
    Column(modifier = Modifier.fillMaxSize()) {
        TitleBar(title = title, onBack = onBack, statusBarInset = true)
        if (loading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        Box(modifier = Modifier.fillMaxSize()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    val view = onCreateWebView(ctx)
                    view.webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            loading = false
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: android.webkit.WebResourceRequest?,
                            error: android.webkit.WebResourceError?
                        ) {
                            super.onReceivedError(view, request, error)
                            // 主文档加载失败时也要收掉进度条，否则用户只能看到「正在打开页面…」永远转着。
                            if (request?.isForMainFrame == true) {
                                loading = false
                            }
                        }

                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: android.webkit.WebResourceRequest?
                        ): Boolean {
                            // 全部留在 WebView 里，跳到外部浏览器会丢掉登录上下文
                            return false
                        }
                    }
                    view.loadUrl(url)
                    view
                }
            )
            if (loading) {
                // 网页要加载几秒，空屏会让人以为打不开。
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(text = "正在打开页面…")
                }
            }
        }
    }
}
