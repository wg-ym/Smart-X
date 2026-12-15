package com.example.smartlife.chaoxing

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import com.example.smartlife.session.SessionStore
import com.example.smartlife.ui.theme.SmartLifeTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONTokener
import kotlin.coroutines.resume

/**
 * 学习通登录页：用户自己在 WebView 里输账号密码、过验证码，App 只负责把登录后的 Cookie 捡起来。
 *
 * 不碰明文密码，也不模拟登录请求——验证码/滑块/二次验证都交给用户和官方页面处理，
 * 这样行为最接近正常浏览器，也最不容易触发风控。
 */
class LoginActivity : ComponentActivity() {

    /** 由 AndroidView 的 factory 创建，供轮询读取 Cookie 用。 */
    private var webView: WebView? = null

    /** 已经保存过 Cookie 并 finish 过，避免轮询重复 setResult。 */
    private var completed = false

    /** 最近一次 onPageFinished 的 URL，抓课表时要先等页面就绪。 */
    private var loadedUrl: String? = null

    /** 等待某个页面加载完成的挂起点，由 onPageFinished 唤醒。 */
    private var pageWaiter: ((String) -> Unit)? = null

    /** 是否已经有一轮轮询在跑，防止 onPageFinished 连续触发时开多个协程。 */
    private var detecting = false

    private val statusText: MutableState<String> = mutableStateOf("正在加载学习通登录页…")

    private val loading: MutableState<Boolean> = mutableStateOf(true)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 用户直接退出时必须是 CANCELED，这里先显式声明一次，免得依赖默认值
        setResult(RESULT_CANCELED)

        // 返回键一律按「放弃登录」处理，和右上角关闭按钮行为一致
        onBackPressedDispatcher.addCallback(this) { cancelAndFinish() }

        setContent {
            SmartLifeTheme {
                LoginScreen(
                    status = statusText.value,
                    loading = loading.value,
                    onClose = { cancelAndFinish() },
                    onCreateWebView = ::createWebView
                )
            }
        }
    }

    override fun onDestroy() {
        webView?.let { view ->
            view.stopLoading()
            (view.parent as? android.view.ViewGroup)?.removeView(view)
            view.destroy()
        }
        webView = null
        super.onDestroy()
    }

    // ------------------------------------------------------------------ WebView

    private fun createWebView(context: Context): WebView {
        val view = WebView(context)
        applySettings(view.settings)

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            // 学习通登录用 passport2 域，但 Cookie 要写到 .chaoxing.com，不放行第三方 Cookie 会丢登录态
            setAcceptThirdPartyCookies(view, true)
        }

        view.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                loading.value = true
                url?.let { considerDetecting(it) }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                loading.value = false
                // 页面已经加载完还挂着「正在加载」会让用户以为卡住了；
                // 只有在没进入登录态检测流程时，才把提示换成引导语。
                if (!completed && !detecting) {
                    statusText.value = if (url != null && isLoginDomain(url)) {
                        "请用你的学习通账号登录，登录成功后会自动返回"
                    } else {
                        "页面已加载，请按提示完成登录"
                    }
                }
                if (url != null) {
                    loadedUrl = url
                    pageWaiter?.invoke(url)
                    pageWaiter = null
                }
                url?.let { considerDetecting(it) }
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                url?.let { considerDetecting(it) }
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                // 全部留在 WebView 里，跳系统浏览器会丢掉登录上下文
                return false
            }
        }

        webView = view
        statusText.value = "正在加载学习通登录页…"
        view.loadUrl(LOGIN_URL)
        return view
    }

    private fun applySettings(settings: WebSettings) {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
    }

    // ------------------------------------------------------------------ 登录态检测

    private fun considerDetecting(url: String) {
        if (completed) return
        // 还在登录页说明用户没登完；passport2 域下即使有 _uid 也可能是登录过程中的中间态
        if (isLoginDomain(url)) return
        if (detecting) return
        if (!SessionStore.isValidCookie(readCookie())) return
        startCookiePolling()
    }

    /**
     * 跳转出登录页并不代表 Cookie 已经落稳（ajax 回写 + 302 之间有时间差），
     * 所以按 500ms 轮询，连续两次快照一致才认为稳定，最多等 10 秒。
     */
    private fun startCookiePolling() {
        detecting = true
        statusText.value = "检测到登录成功，正在保存登录状态…"
        lifecycleScope.launch {
            val deadline = System.currentTimeMillis() + POLL_TIMEOUT_MS
            var previous = ""
            var stable = 0
            while (!completed && System.currentTimeMillis() < deadline) {
                val cookie = readCookie()
                if (SessionStore.isValidCookie(cookie)) {
                    if (cookie == previous) {
                        stable++
                    } else {
                        previous = cookie
                        stable = 1
                    }
                    if (stable >= 2) {
                        saveAndFinish(cookie)
                        return@launch
                    }
                } else {
                    previous = ""
                    stable = 0
                }
                delay(POLL_INTERVAL_MS)
            }
            if (completed) return@launch
            // 超时后如果 Cookie 其实已经可用，仍然接受，免得用户明明登录成功却被当成失败
            val cookie = readCookie()
            if (SessionStore.isValidCookie(cookie)) {
                saveAndFinish(cookie)
            } else {
                detecting = false
                statusText.value = "还没检测到登录成功，请继续在页面里完成登录"
                loading.value = false
            }
        }
    }

    private suspend fun saveAndFinish(cookie: String) {
        if (completed) return
        completed = true
        statusText.value = "登录成功，正在返回…"

        val userName = webView?.let { readUserName(it) }.orEmpty()
        runCatching { CookieManager.getInstance().flush() }

        // 先落盘：后面抓课表哪怕超时/出错，登录状态也不能丢
        SessionStore.get(this@LoginActivity).save(cookie, userName)

        // 顺手在同源上下文里抓一份课表：页面内 fetch 自带 Cookie/Referer/UA，比直连更接近浏览器。
        // 抓不到也不算失败，TimetableSync 会退回直连。
        try {
            captureTimetable(cookie)
        } catch (e: kotlinx.coroutines.CancellationException) {
            // 用户关掉页面导致协程取消，属于正常退出，不能当成抓取失败吞掉
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "登录后抓课表失败，留给直连兜底", e)
        }

        if (isFinishing) return
        setResult(RESULT_OK)
        finish()
    }

    // ------------------------------------------------------------------ 抓同源课表

    /**
     * 在当前 WebView 里用页面自己的 fetch 拿课表 JSON。
     *
     * 为什么不在 App 进程里直接请求：学习通对登录态还有 ticket/Referer/指纹校验，
     * HttpURLConnection 复刻不全；而页面内 fetch 天然全部正确。
     * 整个过程是尽力而为，任何一步失败都静默退出，交给 TimetableSync 的直连兜底。
     */
    private suspend fun captureTimetable(cookie: String) {
        val uid = TimetableSync.extractUid(cookie) ?: return
        val view = webView ?: return

        // 抓到的每一段都先收进这个列表：哪怕后面超时被取消，
        // 已经拿到的周次也不能丢——丢掉就等于「只看到本周」。
        val bodies = ArrayList<WebViewPayload.Body>()
        var complete = false
        var base = ""

        withTimeoutOrNull(CAPTURE_TIMEOUT_MS) {
            statusText.value = "登录成功，正在读取课表…"

            // 只有站在学习通课表站点的页面上，fetch 才是同源请求
            if (!loadedUrl.orEmpty().startsWith(KB_HOST)) {
                statusText.value = "登录成功，正在打开课表页…"
                if (!loadAndWait(view, "$KB_HOST/pc/curriculum/index", LOAD_TIMEOUT_MS)) return@withTimeoutOrNull
            }
            val pageUrl = loadedUrl.orEmpty()
            if (pageUrl.isEmpty() || isLoginDomain(pageUrl)) {
                // Cookie 在学习通 KB 域上还没生效（或被弹回登录页），直连路径去处理
                Log.w(TAG, "课表页仍停在登录域，跳过同源抓取：$pageUrl")
                return@withTimeoutOrNull
            }

            val origin = runCatching {
                val uri = java.net.URI(pageUrl)
                "${uri.scheme}://${uri.authority}"
            }.getOrNull()
            if (origin == null) {
                Log.w(TAG, "课表页地址解析失败，跳过同源抓取：$pageUrl")
                return@withTimeoutOrNull
            }
            val path = runCatching { java.net.URI(pageUrl).path.orEmpty() }.getOrDefault("")
            val cut = path.indexOf("/res")
            // 镜像部署可能带前缀（/chaoxing），mctx 就是 /res 之前那一段
            val mctx = if (cut > 0) path.substring(0, cut) else ""
            base = origin + mctx
            if (base.isNotBlank()) WebViewPayload.rememberBaseUrl(base)

            val first = fetchJson(view, "$base/curriculum/getMyLessons")
                ?: fetchJson(view, "$base/pc/curriculum/getMyLessons")
                ?: return@withTimeoutOrNull
            bodies.add(WebViewPayload.Body(week = null, text = first))

            // 不带 week 时服务端只给当前教学周，所以要逐周再抓一遍才拿得到整学期。
            //
            // 判据只看 maxWeek > 1，不能再用 parsed.inferredWeeks：
            // 真实数据里每一行都带 weeks 字段（值清一色当前周），inferredWeeks 恒为 false，
            // 结果整学期只剩一周的课——这正是「同步后只看得到本周」的根因。
            val parsed = TimetableParser.parsePayload(first, source = "WebView $base")
            if (parsed != null) {
                val declaredMaxWeek = parsed.maxWeek ?: DEFAULT_MAX_WEEK
                val maxWeek = declaredMaxWeek.coerceAtMost(MAX_CAPTURE_WEEKS)
                var weeksFetched = 0
                if (maxWeek > 1) {
                    for (week in 1..maxWeek) {
                        statusText.value = "登录成功，正在读取第 $week/$maxWeek 周课表…"
                        val text = fetchJson(view, "$base/curriculum/getMyLessons?week=$week")
                        if (text == null) continue
                        bodies.add(WebViewPayload.Body(week = week, text = text))
                        weeksFetched++
                    }
                }
                // 每一周都拿到了才算完整；被超时打断时 weeksFetched 会小于 maxWeek
                complete = maxWeek <= 1 || weeksFetched >= maxWeek
                if (!complete && declaredMaxWeek > MAX_CAPTURE_WEEKS) {
                    Log.w(TAG, "学期 $declaredMaxWeek 周超过抓取上限 $MAX_CAPTURE_WEEKS，只抓了前 $MAX_CAPTURE_WEEKS 周")
                }
            }
        }

        if (bodies.isEmpty() || base.isBlank()) {
            Log.w(TAG, "同源抓取没拿到任何响应，交给直连兜底")
            return
        }
        // 放在超时保护外面：超时被取消时也要把已经拿到的周次交出去，
        // 否则用户会看到「同步成功但只有一周」。
        WebViewPayload.offer(uid = uid, baseUrl = base, bodies = bodies, complete = complete)
        Log.d(TAG, "同源抓取完成：${bodies.size} 段（${if (complete) "完整" else "不完整"}），来源 $base")
    }

    private suspend fun loadAndWait(view: WebView, url: String, timeoutMs: Long): Boolean {
        val arrived = CompletableDeferred<String>()
        pageWaiter = { loaded -> if (!arrived.isCompleted) arrived.complete(loaded) }
        view.loadUrl(url)
        val ok = withTimeoutOrNull(timeoutMs) { arrived.await(); true } ?: false
        pageWaiter = null
        return ok
    }

    /**
     * 在页面里发一次 fetch，把响应文本整段读回来。
     * evaluateJavascript 不能等 Promise，所以先让 JS 把结果挂到 window 上，再分段取回，
     * 分段是为了避开跨 binder 传超大字符串的限制。
     */
    private suspend fun fetchJson(view: WebView, url: String): String? {
        val script = FETCH_JS.replace("\$URL", url.replace("'", "\\'"))
        val started = decodeJsString(evaluateString(view, script))
        if (started == null) {
            Log.w(TAG, "fetch 未能发起：$url")
            return null
        }

        val deadline = System.currentTimeMillis() + FETCH_TIMEOUT_MS
        var length = 0
        while (System.currentTimeMillis() < deadline) {
            val error = decodeJsString(evaluateString(view, "window.__SL_ERROR__||''"))
            if (!error.isNullOrEmpty()) {
                Log.w(TAG, "页面内 fetch 失败：$error")
                return null
            }
            val stateText = decodeJsString(evaluateString(view, "window.__SL_STATE__||''"))
            if (stateText == "done") {
                // 数字也包成字符串再取回，避免各 ROM 对 evaluateJavascript 数字返回格式不一致
                length = decodeJsString(
                    evaluateString(view, "String((window.__SL_PAYLOAD__||'').length)")
                )?.toDoubleOrNull()?.toInt() ?: 0
                break
            }
            delay(FETCH_POLL_MS)
        }
        if (length <= 0) {
            Log.w(TAG, "页面内 fetch 超时或返回空：$url")
            return null
        }

        val builder = StringBuilder(length)
        var offset = 0
        while (offset < length) {
            val end = minOf(offset + CHUNK_CHARS, length)
            val chunk = decodeJsString(
                evaluateString(
                    view,
                    "(window.__SL_PAYLOAD__||'').substring($offset,$end)"
                )
            ) ?: return null
            builder.append(chunk)
            offset = end
        }
        return builder.toString()
    }

    private suspend fun evaluateString(view: WebView, script: String): String? =
        withTimeoutOrNull(EVAL_TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                runCatching {
                    view.evaluateJavascript(script) { value ->
                        if (continuation.isActive) continuation.resume(value)
                    }
                }.onFailure {
                    if (continuation.isActive) continuation.resume(null)
                }
            }
        }

    /** evaluateJavascript 回来的是 JSON 字面量，字符串要按 JSON 规则解转义。 */
    private fun decodeJsString(raw: String?): String? {
        if (raw == null) return null
        val text = raw.trim()
        if (text.isEmpty() || text == "null" || text == "undefined") return null
        return runCatching { JSONTokener(text).nextValue() as? String }.getOrNull()
    }

    /**
     * 从聚合后的 Cookie 串里拿不到昵称（_uid 是数字工号），
     * 所以顺手问一下页面上有没有展示姓名的元素；抓不到就留空字符串。
     */
    private suspend fun readUserName(view: WebView): String {
        val raw = withTimeoutOrNull(1500) {
            suspendCancellableCoroutine { continuation ->
                runCatching {
                    view.evaluateJavascript(USER_NAME_JS) { value ->
                        if (continuation.isActive) continuation.resume(value.orEmpty())
                    }
                }.onFailure {
                    if (continuation.isActive) continuation.resume("")
                }
            }
        }.orEmpty()
        return cleanJsString(raw)
    }

    private fun cleanJsString(raw: String): String {
        var text = raw.trim()
        if (text == "null" || text == "undefined") return ""
        if (text.length >= 2 && text.startsWith("\"") && text.endsWith("\"")) {
            text = text.substring(1, text.length - 1)
        }
        text = text.replace("\\\"", "\"").replace("\\/", "/").replace("\u00a0", " ")
            .replace(Regex("\\s+"), " ").trim()
        // 落到这里的名字是要显示给用户看的：太长的多半是标题，带分隔符的多半是拼装字符串
        if (text.length < 2 || text.length > 20) return ""
        if (text.contains('-') || text.contains('|')) return ""
        if (USER_NAME_BLACKLIST.any { text.contains(it) }) return ""
        return text
    }

    /**
     * Cookie 分域存在多个 host 下（.chaoxing.com 的通配 Cookie 也会按请求 URL 返回），
     * 逐个 host 取一遍再按 key 合并，避免漏掉只挂在某个子域的登录票据。
     */
    private fun readCookie(): String {
        val manager = CookieManager.getInstance()
        val merged = LinkedHashMap<String, String>()
        for (url in COOKIE_URLS) {
            val raw = runCatching { manager.getCookie(url) }.getOrNull().orEmpty()
            for (part in raw.split(';')) {
                val trimmed = part.trim()
                val eq = trimmed.indexOf('=')
                if (eq <= 0) continue
                val key = trimmed.substring(0, eq).trim()
                val value = trimmed.substring(eq + 1).trim()
                if (key.isEmpty() || value.isEmpty()) continue
                merged.putIfAbsent(key, value)
            }
        }
        return merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    private fun isLoginDomain(url: String): Boolean {
        val host = runCatching { java.net.URI(url).host.orEmpty() }.getOrDefault("").lowercase()
        if (host.isEmpty()) return true
        return LOGIN_HOST_MARKERS.any { host.contains(it) }
    }

    private fun cancelAndFinish() {
        if (completed) {
            // 登录态已经落盘了，抓课表只是尽力而为：用户不想等就让他直接走，结果仍算成功
            if (!isFinishing) {
                setResult(RESULT_OK)
                finish()
            }
            return
        }
        completed = true
        setResult(RESULT_CANCELED)
        finish()
    }

    companion object {

        /** 与 contracts.md 一致：调用方用 RESULT_OK 判定成功，这里给个具名常量方便阅读。 */
        const val RESULT_LOGGED_IN = -1 // == Activity.RESULT_OK

        private const val LOGIN_URL = "https://passport2.chaoxing.com/login?fid=&refer=http://i.chaoxing.com"

        private const val POLL_INTERVAL_MS = 500L
        private const val POLL_TIMEOUT_MS = 10_000L

        private const val TAG = "ChaoxingSync"

        /** 课表站点。抓同源课表时必须站到它的页面上，fetch 才算同源。 */
        private const val KB_HOST = "https://kb.chaoxing.com"

        /** 登录成功后抓课表的整体预算，超时就算了，不能让用户卡在登录页。 */
        private const val CAPTURE_TIMEOUT_MS = 30_000L
        private const val LOAD_TIMEOUT_MS = 15_000L
        private const val FETCH_TIMEOUT_MS = 8_000L
        private const val FETCH_POLL_MS = 150L
        private const val EVAL_TIMEOUT_MS = 5_000L

        /** evaluateJavascript 一次回传整段 JSON 会撑爆 binder，按块取回再拼。 */
        private const val CHUNK_CHARS = 200_000

        private const val DEFAULT_MAX_WEEK = 25
        private const val MAX_CAPTURE_WEEKS = 25

        /**
         * 在页面上下文里发请求，把结果挂到 window 上等 Kotlin 侧来取。
         * evaluateJavascript 无法等待 Promise，所以只能这样轮询状态；
         * 用 credentials:'include' 让浏览器自己带上全部 Cookie。
         */
        private val FETCH_JS = """
            (function () {
              window.__SL_STATE__ = 'loading';
              window.__SL_PAYLOAD__ = '';
              window.__SL_ERROR__ = '';
              try {
                fetch('${'$'}URL', { credentials: 'include' })
                  .then(function (r) { return r.text(); })
                  .then(function (t) {
                    window.__SL_PAYLOAD__ = t || '';
                    window.__SL_STATE__ = 'done';
                  })
                  .catch(function (e) {
                    window.__SL_ERROR__ = String(e);
                    window.__SL_STATE__ = 'error';
                  });
              } catch (e) {
                window.__SL_ERROR__ = String(e);
                window.__SL_STATE__ = 'error';
              }
              return 'started';
            })()
        """.trimIndent()

        private val LOGIN_HOST_MARKERS = listOf("passport", "sso", "login")

        private val COOKIE_URLS = listOf(
            "https://chaoxing.com",
            "https://i.chaoxing.com",
            "https://passport2.chaoxing.com",
            "https://kb.chaoxing.com",
            "https://mooc1.chaoxing.com",
            "https://i.mooc.chaoxing.com"
        )

        /** title 或页面文本里常见的「不是姓名」片段，命中即视为无效。 */
        private val USER_NAME_BLACKLIST = listOf(
            "首页", "学习通", "个人空间", "消息", "通知", "课程", "空间",
            "超星", "登录", "我的", "home", "Home"
        )

        /**
         * 姓名只从「明确用来放姓名的元素」里取，取不到就返回空串。
         *
         * 之前的版本用了裸 `.name` 选择器、title 兜底也不加过滤，于是「首页-学习通」里的
         * 「首页」被当成了姓名。姓名抓错比抓不到更糟：空串时界面会退回显示账号 id。
         */
        private val USER_NAME_JS = """
            (function () {
              var BAD = ['首页', '学习通', '个人空间', '消息', '通知', '课程', '空间',
                         '超星', '登录', '我的', 'home', 'Home'];
              function ok(v) {
                if (!v) return '';
                v = String(v).replace(/\s+/g, ' ').trim();
                if (v.length < 2 || v.length > 20) return '';
                if (v.indexOf('-') >= 0 || v.indexOf('|') >= 0) return '';
                for (var i = 0; i < BAD.length; i++) {
                  if (v === BAD[i] || v.indexOf(BAD[i]) >= 0) return '';
                }
                // 中文姓名必然含汉字；留学生/外教账号则是纯拉丁字母，两种都要认。
                // 其它形状（纯数字、中拉丁混排的标题碎片）一律丢掉。
                var han = /[\u4e00-\u9fa5]/.test(v);
                var latin = /^[A-Za-z][A-Za-z .'\u00b7]*$/.test(v);
                if (!han && !latin) return '';
                return v;
              }
              try {
                var selectors = ['.userName', '.user-name', '.user_name', '#userName',
                                 '.personName', '.person_name', '#personName',
                                 '.header-name', '.stuName',
                                 '.userInfo .name', '.user-info .name', '.myInfo .name'];
                for (var i = 0; i < selectors.length; i++) {
                  var el = document.querySelector(selectors[i]);
                  var hit = ok(el && el.innerText);
                  if (hit) return hit;
                }
                // title 形如「张三 - 学习通」「首页-学习通」，只看分隔符前面那段
                var head = (document.title || '').split(/[-|_\u2014]/)[0];
                var fromTitle = ok(head);
                if (fromTitle) return fromTitle;
              } catch (e) {}
              return '';
            })()
        """.trimIndent()

        fun intent(context: Context): Intent = Intent(context, LoginActivity::class.java)
    }
}

/**
 * 简单的登录容器：顶部一条工具栏（标题 + 关闭），下面整块是 WebView。
 * 不用 TopAppBar/FloatingActionButton 之类需要实验性注解的组件，减少编译面。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun LoginScreen(
    status: String,
    loading: Boolean,
    onClose: () -> Unit,
    onCreateWebView: (Context) -> WebView
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Surface(
            tonalElevation = 3.dp,
            shadowElevation = 3.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "学习通登录",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = status,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TextButton(onClick = onClose) { Text("关闭") }
            }
        }

        if (loading) {
            Text(
                text = "加载中…",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
            )
        }

        AndroidView(
            factory = { context -> onCreateWebView(context) },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        )
    }
}
