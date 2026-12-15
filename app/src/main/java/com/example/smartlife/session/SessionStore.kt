package com.example.smartlife.session

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 登录态：学习通 Cookie 的本地保管处。
 *
 * 登录动作由内嵌 WebView 完成（用户自己输账号密码、过验证码），
 * 这里只负责保存 WebView 拿到的 Cookie，并在之后请求接口时带上。
 * 不保存明文密码。
 */
class SessionStore private constructor(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    private val _cookie = MutableStateFlow(prefs.getString(KEY_COOKIE, null).orEmpty())
    val cookie: StateFlow<String> = _cookie.asStateFlow()

    private val _userName = MutableStateFlow(prefs.getString(KEY_USER, null).orEmpty())
    val userName: StateFlow<String> = _userName.asStateFlow()

    val currentCookie: String get() = _cookie.value
    val currentUserName: String get() = _userName.value

    val isLoggedIn: Boolean get() = isValidCookie(_cookie.value)

    /** 保存登录态。Cookie 必须是 "k=v; k=v" 形式。 */
    @Synchronized
    fun save(cookie: String, userName: String = "") {
        val clean = cookie.trim()
        prefs.edit()
            .putString(KEY_COOKIE, clean)
            .putString(KEY_USER, userName.trim())
            .apply()
        _cookie.value = clean
        _userName.value = userName.trim()
    }

    @Synchronized
    fun clear() {
        prefs.edit().remove(KEY_COOKIE).remove(KEY_USER).apply()
        _cookie.value = ""
        _userName.value = ""
    }

    /** 把 Cookie 字符串解析成 Map，方便网络层逐个塞进请求头。 */
    fun cookieMap(cookie: String = currentCookie): Map<String, String> =
        cookie.split(';')
            .mapNotNull { part ->
                val trimmed = part.trim()
                val eq = trimmed.indexOf('=')
                if (eq <= 0) null else trimmed.substring(0, eq).trim() to trimmed.substring(eq + 1).trim()
            }
            .filter { it.first.isNotEmpty() && it.second.isNotEmpty() }
            .toMap()

    companion object {
        private const val PREF_NAME = "smart_life_session"
        private const val KEY_COOKIE = "cookie"
        private const val KEY_USER = "user_name"

        /** 登录成功后学习通一定会下发 _uid（以及 _d）。没有它就算没登录。 */
        private val REQUIRED_KEYS = setOf("_uid", "UID")

        fun isValidCookie(cookie: String): Boolean {
            if (cookie.isBlank()) return false
            val keys = cookie.split(';')
                .map { it.trim().substringBefore('=').trim() }
                .filter { it.isNotEmpty() }
                .toSet()
            return keys.any { it in REQUIRED_KEYS }
        }

        @Volatile
        private var instance: SessionStore? = null

        fun get(context: Context): SessionStore =
            instance ?: synchronized(this) {
                instance ?: SessionStore(context).also { instance = it }
            }
    }
}
