package com.example.smartlife.chaoxing

import android.util.Log

/**
 * 登录阶段在 WebView 页面里抓到的同源课表响应。
 *
 * 为什么需要它：学习通对「带 Cookie 直连」还有额外校验（登录态 ticket、Referer、风控指纹），
 * HttpURLConnection 很难完整复刻，容易被判成未登录；而 WebView 里的 fetch 天然带正确的
 * Origin/Cookie/UA。所以登录成功时顺手抓一份，同步时优先消费。
 * 注意：这条路径同样没有实测拿到过真实 200 数据体，不能当成已验证。
 *
 * 为什么只放内存：这是几百 KB 的原始 JSON，只在「登录 → 首次同步」这个窗口里有价值，
 * 落 SharedPreferences 会拖慢冷启动还得自己清理，不如跟着进程走。
 */
object WebViewPayload {

    private const val TAG = "ChaoxingSync"

    /** 超过这个时长的数据不再使用：课表可能已经变了，长时间保留反而会给出过期的「同步成功」。 */
    private const val TTL_MS = 10 * 60 * 1000L

    /** 一段响应。`week` 为 null 表示这次请求没带 week 参数（服务端只返回当前教学周）。 */
    class Body(val week: Int?, val text: String)

    class Entry internal constructor(
        val uid: String,
        val baseUrl: String,
        val bodies: List<Body>,
        /** 逐周抓取是否跑完了。没跑完说明后面几周的课还没拿到，同步时要如实告诉用户。 */
        val complete: Boolean,
        val capturedAt: Long
    )

    @Volatile
    private var entry: Entry? = null

    /**
     * 最近一次成功打开过的课表站点根地址。
     * 镜像部署的前缀不一样（可能是 `https://kb.chaoxing.com/chaoxing`），
     * 所以直连时的 base 必须从实际页面推导，不能硬编码。
     */
    @Volatile
    var lastBaseUrl: String? = null
        private set

    fun offer(uid: String, baseUrl: String, bodies: List<Body>, complete: Boolean = true) {
        if (uid.isBlank() || bodies.isEmpty()) return
        val normalized = baseUrl.trim().trimEnd('/')
        if (normalized.startsWith("http")) lastBaseUrl = normalized
        entry = Entry(uid, normalized, bodies.toList(), complete, System.currentTimeMillis())
        Log.d(TAG, "已缓存 WebView 抓取的课表：${bodies.size} 段（完整=$complete），来源 $normalized")
    }

    /**
     * 只记下站点根地址，不缓存响应内容。
     * 抓取被超时打断时用：响应可能一段都没有，但直连兜底仍然需要知道真实的 base。
     */
    fun rememberBaseUrl(baseUrl: String) {
        val normalized = baseUrl.trim().trimEnd('/')
        if (normalized.startsWith("http")) lastBaseUrl = normalized
    }

    /** 取一份仍然有效、且属于当前账号的抓取结果。 */
    fun read(uid: String): Entry? {
        val current = entry ?: return null
        if (current.uid != uid.trim()) return null
        if (System.currentTimeMillis() - current.capturedAt > TTL_MS) {
            entry = null
            return null
        }
        return current
    }

    fun clear() {
        entry = null
    }
}
