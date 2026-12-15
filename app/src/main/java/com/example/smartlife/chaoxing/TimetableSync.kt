package com.example.smartlife.chaoxing

import android.content.Context
import android.util.Log
import com.example.smartlife.model.Course
import com.example.smartlife.model.CourseSession
import com.example.smartlife.model.SectionGroup
import com.example.smartlife.model.SyncResult
import com.example.smartlife.model.TimetableSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 学习通课表同步。
 *
 * 接口地址是实测 + 前端代码反推出来的，详细证据见 docs/chaoxing-api-recon.md。
 * 两条路径按可靠性排序：
 *
 * 1. WebView 同源抓取（优先）：登录成功后由 LoginActivity 在课表页里 fetch 一次，结果走 [WebViewPayload]。
 *    它自带正确 Cookie / Referer / UA / 风控指纹，绕开了直连复刻不全的问题；
 *    注意这条路径的真实 200 数据体尚未被验证过（见 docs/chaoxing-api-recon.md §8.5）。
 * 2. HttpURLConnection 直连：用 SessionStore 里的 Cookie 复刻同样的请求，作为兜底。
 *
 * 关于 week：不带 week 参数时服务端只返回**当前教学周**，所以逐周抓再合并。
 * 关于 earlyMorningSection 节次偏移：在 TimetableParser 里处理，这里只负责合并。
 */
object TimetableSync {

    private const val TAG = "ChaoxingSync"

    /** 直连时的默认域名；镜像部署的其它前缀从 WebView 实际页面推导，见 [WebViewPayload.lastBaseUrl]。 */
    private const val KB_HOST = "https://kb.chaoxing.com"

    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 20_000
    private const val MAX_BODY_BYTES = 2 * 1024 * 1024

    /** 一次同步最多发多少个请求。逐周抓时这是硬上限，避免把用户的流量和等待时间拖垮。 */
    private const val MAX_REQUESTS = 30

    /**
     * 第一轮「试探哪个接口能应答」最多花掉的请求数。
     *
     * 候选接口有 7 个、镜像 base 还可能有第二个，如果不单独设限，探测就能把 30 次额度吃光，
     * 逐周抓取一个请求都轮不到——那又变回「只看到本周」。留 22 次给周次扫描。
     */
    private const val PROBE_LIMIT = 8

    /** 拿不到 curriculum.maxWeek 时的保守值（学习通前端默认 25 周）。 */
    private const val DEFAULT_MAX_WEEK = 25

    /** 导出原始数据时单段响应的字符上限（约 300 KB），超出即截断并在文件里说明。 */
    private const val EXPORT_SEGMENT_CHARS = 300 * 1024

    private const val UA =
        "Mozilla/5.0 (Linux; Android 13; Pixel 6) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

    /** 一个候选接口。 */
    private class Candidate(
        val url: String,
        val method: String = "GET",
        val form: Map<String, String> = emptyMap(),
        /** 是否把响应当 HTML 兜底再抠一遍内嵌 JSON（课表页那种） */
        val allowHtmlFallback: Boolean = false
    ) {
        /** 只换地址、保留方法与表单，逐周抓取时用。 */
        fun copyWithUrl(newUrl: String): Candidate =
            Candidate(newUrl, method, form, allowHtmlFallback)
    }

    private class Response(val code: Int, val body: String)

    /** 第一轮命中的接口 + 它的解析结果，后续逐周抓取沿用同一个地址。 */
    private class Seed(val candidate: Candidate, val parsed: TimetableParser.Parsed)

    /**
     * @param cookie SessionStore.currentCookie
     */
    suspend fun sync(cookie: String): SyncResult = withContext(Dispatchers.IO) {
        val trimmed = cookie.trim()
        if (trimmed.isBlank()) return@withContext SyncResult.NotLoggedIn
        val uid = extractUid(trimmed) ?: return@withContext SyncResult.NotLoggedIn

        // WebView 抓到的数据是实测唯一可靠来源，有就先用
        fromWebView(uid)?.let { return@withContext it }

        val tried = LinkedHashSet<String>()
        val warnings = LinkedHashSet<String>()
        var anyResponse = false
        var sawAuthFailure = false
        var containerFound = false
        var lastErrorLine: String? = null
        var requestCount = 0

        val baseUrls = ArrayList<String>()
        WebViewPayload.lastBaseUrl?.takeIf { it.isNotBlank() }?.let { baseUrls.add(it.trimEnd('/')) }
        if (KB_HOST !in baseUrls) baseUrls.add(KB_HOST)

        // ---- 第一轮：找一个能应答的接口，同时拿 curriculum 元信息（maxWeek / 节次表 / 开学日）
        var seed: Seed? = null
        var probeCount = 0
        outer@ for (base in baseUrls) {
            for (candidate in candidates(base, uid)) {
                // 探测额度单独封顶：否则候选 URL 一多，逐周抓取就一次都轮不到
                if (requestCount >= MAX_REQUESTS || probeCount >= PROBE_LIMIT) break@outer
                probeCount++
                requestCount++
                tried.add("${candidate.method} ${candidate.url}")

                val response = try {
                    request(candidate, trimmed)
                } catch (e: Exception) {
                    lastErrorLine = e.message ?: e.javaClass.simpleName
                    Log.w(TAG, "请求失败 ${candidate.method} ${candidate.url}", e)
                    warnings.add("请求失败：${candidate.url}（$lastErrorLine）")
                    continue
                }
                anyResponse = true

                if (response.code in 300..399) {
                    // 302 到 passport 就是没登录；这里不跟随跳转，直接按未登录记账
                    sawAuthFailure = true
                    Log.w(TAG, "被重定向（很可能是登录墙）：${candidate.url} -> ${response.code}")
                    continue
                }
                if (response.code !in 200..299) {
                    warnings.add("${candidate.url} 返回 HTTP ${response.code}")
                    continue
                }

                val body = response.body
                if (isAuthFailure(body)) {
                    sawAuthFailure = true
                    Log.w(TAG, "接口返回未登录语义：${candidate.url}")
                    continue
                }

                // 信封层先判：result != 1 是业务失败，别把 "result":"0" 当成数据
                if (TimetableParser.envelopeOk(body) == false) {
                    val message = TimetableParser.envelopeMessage(body).orEmpty()
                    if (message.contains("登录")) sawAuthFailure = true
                    warnings.add("${candidate.url} 返回：${message.ifBlank { "result != 1" }}")
                    Log.w(TAG, "业务失败 ${candidate.url}：$message")
                    continue
                }

                if (!candidate.allowHtmlFallback && !body.trimStart().startsWith("{") &&
                    !body.trimStart().startsWith("[")
                ) {
                    warnings.add("${candidate.url} 返回的不是 JSON")
                    continue
                }

                val parsed = TimetableParser.parsePayload(
                    raw = body,
                    source = "${candidate.method} ${candidate.url}"
                )
                if (parsed == null) {
                    warnings.add("响应不是可解析的 JSON：${candidate.url}")
                    continue
                }
                if (parsed.containerFound) containerFound = true

                if (parsed.hasSessions || parsed.acknowledgedEmpty || parsed.maxWeek != null) {
                    seed = Seed(candidate, parsed)
                    break@outer
                }
            }
        }

        if (seed == null) {
            return@withContext when {
                sawAuthFailure && !containerFound -> SyncResult.NotLoggedIn
                !anyResponse -> SyncResult.Failure(
                    "连不上学习通服务器，请检查网络后重试" +
                        (lastErrorLine?.let { "（$it）" } ?: "")
                )
                containerFound -> SyncResult.Failure(
                    "学习通返回了数据，但没有一条能解析成课表。接口可能已变更，请把下面的地址反馈给开发者。"
                )
                else -> SyncResult.Failure(
                    "学习通课表接口不可用，接口可能已变更。已尝试：" + tried.joinToString("；")
                )
            }
        }

        val seedParsed = seed.parsed
        val merger = Merger()
        // 多校区 / 特殊周次作息：第一份默认表在 snapshot.sections，其余分组按 id 去重累积
        val sectionGroups = ArrayList<SectionGroup>()
        seedParsed.snapshot.sectionGroups?.forEach { group ->
            if (sectionGroups.none { it.id == group.id }) sectionGroups.add(group)
        }

        // ---- 第二轮：服务端不带 week 只给当前教学周，所以逐周补齐。
        //
        // 判据只有一个：maxWeek > 1 就逐周抓。
        // 曾经用 parsed.inferredWeeks 做前置条件，结果是真实数据里每行都带 weeks 字段
        // （值清一色当前周），inferredWeeks=false 于是整学期只剩一周的课。
        // 现在的做法是无论响应里写没写 weeks，都逐周重抓取并集——多花的请求换取「整学期不缺课」。
        val maxWeek = seedParsed.maxWeek ?: DEFAULT_MAX_WEEK
        val needWeeklyScan = maxWeek > 1
        var weeksDone = 0
        if (!needWeeklyScan) {
            seedParsed.snapshot.sessions.forEach(merger::add)
        } else {
            // 第一轮那次响应本身就是某一周的数据（不一定是第 1 周），先并进去再逐周补
            seedParsed.snapshot.sessions.forEach(merger::add)
            for (week in 1..maxWeek) {
                // 撞上请求上限就停下来并如实告知，绝不抛异常：已经抓到的周次仍然是有效结果
                if (requestCount >= MAX_REQUESTS) {
                    warnings.add(
                        "学期共 $maxWeek 周，但按请求数上限只逐周抓到了 $weeksDone 周，" +
                            "后面的周次可能缺课"
                    )
                    break
                }
                requestCount++
                val url = withWeek(seed.candidate.url, week)
                tried.add("GET $url")
                val response = try {
                    // 沿用命中的那个接口：方法、表单、是否允许 HTML 兜底都保持一致，
                    // 逐周只是多了 week 参数，不该换成另一条路径
                    request(seed.candidate.copyWithUrl(url), trimmed)
                } catch (e: Exception) {
                    Log.w(TAG, "抓第 $week 周失败", e)
                    warnings.add("第 $week 周抓取失败（${e.message ?: e.javaClass.simpleName}）")
                    continue
                }
                if (response.code !in 200..299) {
                    warnings.add("第 $week 周返回 HTTP ${response.code}")
                    continue
                }
                val parsed = TimetableParser.parsePayload(
                    raw = response.body,
                    source = "GET $url",
                    fallbackWeek = week
                ) ?: continue
                parsed.snapshot.sessions.forEach(merger::add)
                weeksDone++
                // 逐周响应里若也带了分组作息，合并进快照（第一份为准，避免同名互相覆盖）
                parsed.snapshot.sectionGroups?.forEach { group ->
                    if (sectionGroups.none { it.id == group.id }) sectionGroups.add(group)
                }
            }
        }

        val sessions = merger.sessions()
        if (sessions.isEmpty()) {
            return@withContext if (seedParsed.acknowledgedEmpty) {
                // 接口明确应答「成功但零门课」：这是真实结果，不是解析失败。
                // 空 snapshot 交给 AppDataCodec.merge 时不会覆盖用户已有课表。
                SyncResult.Success(
                    seedParsed.snapshot,
                    warnings = warnings.toList() +
                        "学习通返回了空课表：当前账号可能还没选课，或学期未配置"
                )
            } else {
                SyncResult.Failure(
                    "学习通返回了数据，但没有一条能解析成课表。接口可能已变更，请把下面的地址反馈给开发者。" +
                        "已尝试：" + tried.joinToString("；")
                )
            }
        }

        val snapshot = TimetableSnapshot(
            courses = buildCourses(sessions),
            sessions = sessions,
            sections = seedParsed.snapshot.sections,
            sectionGroups = sectionGroups.takeIf { it.isNotEmpty() },
            termStart = seedParsed.snapshot.termStart,
            totalWeeks = seedParsed.maxWeek ?: seedParsed.snapshot.totalWeeks,
            // 把「抓了几周 / 一共几周」写进来源，设置页能一眼看出有没有被请求上限截断
            source = buildString {
                append("学习通 curriculum/getMyLessons（${tried.size} 次请求")
                if (needWeeklyScan) append("，已抓 $weeksDone/$maxWeek 周")
                append("）")
            }
        )
        SyncResult.Success(snapshot, warnings.toList())
    }

    // ------------------------------------------------------------------ 导出原始数据

    /**
     * 把同步过程中服务端返回的原文原样导出成一个文本文件，供排查「字段名对不上」这类问题。
     *
     * 和 [sync] 走同一批候选 URL，但这里不解析、不丢弃，能看到什么就写什么。
     * 逐周部分只导第 1 周与当前周：整学期导完文件会大到没法发出去，而排查字段名两条就够。
     * 文件里绝不写 Cookie 原文——原文等于账号凭证，导出文件常被发给别人看。
     *
     * @param context 只为读 App 版本号写进文件头；调用方传 applicationContext 即可
     * @param targetFile 由调用方决定路径（例如 getExternalFilesDir(null) 下），本方法只负责写
     */
    suspend fun exportRaw(context: Context, cookie: String, targetFile: File): SyncResult =
        withContext(Dispatchers.IO) {
            val trimmed = cookie.trim()
            val uid = extractUid(trimmed)
            val text = StringBuilder()
            var requestCount = 0
            var capturedBytes = 0L

            fun appendSegment(header: String, body: String) {
                text.append(header).append('\n')
                if (body.length > EXPORT_SEGMENT_CHARS) {
                    text.append(body, 0, EXPORT_SEGMENT_CHARS)
                    text.append("\n…（本段响应过长，已截断到 $EXPORT_SEGMENT_CHARS 字符，")
                        .append("原始 ${body.length} 字符）")
                } else {
                    text.append(body)
                }
                text.append("\n\n")
                capturedBytes += body.length
            }

            val baseUrls = ArrayList<String>()
            WebViewPayload.lastBaseUrl?.takeIf { it.isNotBlank() }?.let { baseUrls.add(it.trimEnd('/')) }
            if (KB_HOST !in baseUrls) baseUrls.add(KB_HOST)
            val plannedUrls = baseUrls.flatMap { base -> candidates(base, uid.orEmpty()).map { it.url } }

            text.append("学习通课表同步原始响应\n")
            text.append("抓取时间：").append(formatTime(System.currentTimeMillis())).append('\n')
            text.append("App 版本：").append(readVersionName(context)).append('\n')
            text.append(
                when {
                    uid == null -> "cookie: 无效（没有 _uid，请先登录）"
                    else -> "cookie: 有效（uid 已脱敏：${uid.take(3)}***）"
                }
            ).append('\n')
            text.append("说明：仅导出第 1 周与当前周，用于核对字段名。\n")
            text.append("候选 URL：\n")
            plannedUrls.forEach { text.append("  - ").append(it).append('\n') }
            text.append('\n')

            // ---- 候选接口逐个探一遍，每个响应都落盘
            var seedCandidate: Candidate? = null
            var seedParsed: TimetableParser.Parsed? = null
            probe@ for (base in baseUrls) {
                for (candidate in candidates(base, uid.orEmpty())) {
                    if (requestCount >= MAX_REQUESTS) break@probe
                    requestCount++
                    val startedAt = System.currentTimeMillis()
                    val response = try {
                        request(candidate, trimmed)
                    } catch (e: Exception) {
                        val cost = System.currentTimeMillis() - startedAt
                        appendSegment(
                            "===== ${candidate.method} ${candidate.url} -> 请求失败（$cost ms）=====",
                            e.message ?: e.javaClass.simpleName
                        )
                        continue
                    }
                    val cost = System.currentTimeMillis() - startedAt
                    appendSegment(
                        "===== ${candidate.method} ${candidate.url} -> HTTP ${response.code}, " +
                            "${response.body.length} bytes, $cost ms =====",
                        response.body
                    )
                    if (seedCandidate == null && response.code in 200..299) {
                        val parsed = TimetableParser.parsePayload(
                            raw = response.body,
                            source = "${candidate.method} ${candidate.url}"
                        )
                        if (parsed != null && (parsed.hasSessions || parsed.maxWeek != null)) {
                            seedCandidate = candidate
                            seedParsed = parsed
                        }
                    }
                }
            }

            // ---- 逐周：只导第 1 周与当前周
            val currentWeek = seedParsed?.currentWeek
            if (seedCandidate != null) {
                val weeks = LinkedHashSet<Int>().apply {
                    add(1)
                    currentWeek?.let { add(it) }
                }
                if (currentWeek == null) {
                    text.append("说明：响应里没有读到当前教学周（currentWeek/realCurrentWeek），仅导出第 1 周。\n\n")
                }
                for (week in weeks) {
                    if (requestCount >= MAX_REQUESTS) break
                    requestCount++
                    val url = withWeek(seedCandidate.url, week)
                    val startedAt = System.currentTimeMillis()
                    val response = try {
                        request(seedCandidate.copyWithUrl(url), trimmed)
                    } catch (e: Exception) {
                        val cost = System.currentTimeMillis() - startedAt
                        appendSegment(
                            "===== GET $url -> 请求失败（$cost ms）=====",
                            e.message ?: e.javaClass.simpleName
                        )
                        continue
                    }
                    val cost = System.currentTimeMillis() - startedAt
                    appendSegment(
                        "===== GET $url -> HTTP ${response.code}, ${response.body.length} bytes, $cost ms =====",
                        response.body
                    )
                }
            }

            if (capturedBytes <= 0L) {
                return@withContext SyncResult.Failure("没抓到任何响应，请确认已登录并能联网")
            }

            try {
                targetFile.parentFile?.mkdirs()
                targetFile.writeText(text.toString(), Charsets.UTF_8)
            } catch (e: Exception) {
                Log.w(TAG, "导出原始数据失败：${targetFile.absolutePath}", e)
                return@withContext SyncResult.Failure(
                    "写文件失败（${e.message ?: e.javaClass.simpleName}），请换个目录再试"
                )
            }

            Log.d(TAG, "导出原始数据：${targetFile.absolutePath}（$requestCount 次请求，$capturedBytes 字符）")
            SyncResult.RawDump(
                filePath = targetFile.absolutePath,
                byteCount = targetFile.length(),
                requestCount = requestCount
            )
        }

    private fun formatTime(millis: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(Date(millis))

    // buildFeatures 里没开 buildConfig，拿不到 BuildConfig.VERSION_NAME，只能问 PackageManager
    private fun readVersionName(context: Context): String = try {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        "${info.versionName ?: "?"}（${info.longVersionCode}）"
    } catch (e: Exception) {
        "未知"
    }

    // ------------------------------------------------------------------ WebView 抓取结果

    /**
     * 消费登录阶段抓到的同源响应。解析失败不当作失败——还有直连兜底。
     */
    private fun fromWebView(uid: String): SyncResult? {
        val captured = WebViewPayload.read(uid) ?: return null
        val merger = Merger()
        val groups = ArrayList<SectionGroup>()
        var acknowledgedEmpty = false
        var first: TimetableParser.Parsed? = null
        val warnings = LinkedHashSet<String>()
        if (!captured.complete) {
            // 登录页那边没抓完所有周次，用户看到的可能只是部分课表，必须说清楚
            warnings.add("登录时只抓到了部分周次的课表，可能缺少后几周的课，可稍后重新同步")
        }

        for (body in captured.bodies) {
            val parsed = TimetableParser.parsePayload(
                raw = body.text,
                source = "WebView ${captured.baseUrl}（week=${body.week ?: "当前"}）",
                fallbackWeek = body.week
            ) ?: continue
            if (first == null) first = parsed
            if (parsed.acknowledgedEmpty) acknowledgedEmpty = true
            warnings.addAll(parsed.warnings)
            parsed.snapshot.sessions.forEach(merger::add)
            parsed.snapshot.sectionGroups?.forEach { group ->
                if (groups.none { it.id == group.id }) groups.add(group)
            }
        }

        val sessions = merger.sessions()
        val base = first ?: return null
        if (sessions.isEmpty()) {
            if (!acknowledgedEmpty) return null
            WebViewPayload.clear()
            return SyncResult.Success(
                base.snapshot,
                warnings = warnings.toList() + "学习通返回了空课表：当前账号可能还没选课，或学期未配置"
            )
        }

        WebViewPayload.clear()
        Log.d(TAG, "使用 WebView 抓取的课表：${sessions.size} 条")
        return SyncResult.Success(
            snapshot = TimetableSnapshot(
                courses = buildCourses(sessions),
                sessions = sessions,
                sections = base.snapshot.sections,
                sectionGroups = groups.takeIf { it.isNotEmpty() },
                termStart = base.snapshot.termStart,
                totalWeeks = base.maxWeek ?: base.snapshot.totalWeeks,
                source = "学习通 WebView 同源抓取"
            ),
            warnings = warnings.toList()
        )
    }

    // ------------------------------------------------------------------ 合并

    /**
     * 逐周抓取会把同一门课重复返回（每周一条），所以要按「不含周次的身份」合并，
     * 再把各周并成 weeks。身份里带 location/teacher 是为了区分同名的不同课头。
     */
    private class Merger {
        private val sessions = LinkedHashMap<String, CourseSession>()
        private val weeks = LinkedHashMap<String, LinkedHashSet<Int>>()

        fun add(session: CourseSession) {
            val id = identity(session)
            sessions[id] = session
            if (session.weeks.isNotEmpty()) {
                weeks.getOrPut(id) { LinkedHashSet() }.addAll(session.weeks)
            }
        }

        fun sessions(): List<CourseSession> = sessions.entries.map { (id, s) ->
            // 有周次信息就用合并后的并集；一条周次都没拿到才算「每周都上」
            val merged = weeks[id]?.sorted().orEmpty()
            s.copy(
                key = "${s.courseId}#${s.dayOfWeek}#${s.startSection}-${s.endSection}#" +
                    merged.joinToString(",") + "#${s.sectionGroupId.orEmpty()}",
                weeks = merged
            )
        }

        private fun identity(s: CourseSession): String = listOf(
            s.courseName,
            s.dayOfWeek.toString(),
            s.startSection.toString(),
            s.endSection.toString(),
            s.location,
            s.teacher,
            // 同一门课在两个校区可能作息不同，属于两个课块，不能被合并掉
            s.sectionGroupId.orEmpty()
        ).joinToString("|")
    }

    private fun buildCourses(sessions: List<CourseSession>): List<Course> =
        sessions.groupBy { it.courseId }.map { (id, list) ->
            Course(
                id = id,
                name = list.first().courseName,
                teacher = list.map { it.teacher }.firstOrNull { it.isNotBlank() }.orEmpty(),
                location = list.map { it.location }.firstOrNull { it.isNotBlank() }.orEmpty()
            )
        }

    // ------------------------------------------------------------------ 候选接口

    /**
     * 候选顺序即优先级。以 /pc/ 开头的路径被登录过滤器包住（未登录时连不存在的路径都 302），
     * 真正映射的接口在去掉 /pc 前缀之后，所以非 /pc 路径排前面，/pc 变体垫底做兼容。
     * `base` 可能带镜像前缀（例如 https://kb.chaoxing.com/chaoxing），不能硬编码成空串。
     */
    private fun candidates(base: String, uid: String): List<Candidate> = listOf(
        Candidate("$base/curriculum/getMyLessons"),
        Candidate("$base/pc/curriculum/getMyLessons"),
        Candidate("$base/pc/curriculum/getMyLessons?fid=0"),
        Candidate(
            "$base/curriculum/getMyLessons",
            method = "POST",
            form = mapOf("fid" to "0", "personId" to uid)
        ),
        Candidate("$base/curriculum/getMyLessons?fid=0&personId=$uid")
    )
    // 真实导出证实 `/curriculum/index` 与 `/pc/curriculum/index` 都是 HTTP 404，
    // 早先把它们当「可以从 HTML 里抠内联 JSON」的兜底只会白烧请求预算
    // （每次同步最多 30 次，见 MAX_REQUESTS），所以从这里删掉。

    private fun withWeek(url: String, week: Int): String {
        val separator = if (url.contains('?')) '&' else '?'
        // curTime 是学习通前端自己带的防缓存参数，不加会被中间层回落到旧缓存
        return "$url${separator}week=$week&curTime=${System.currentTimeMillis()}"
    }

    // ------------------------------------------------------------------ 网络

    private fun request(candidate: Candidate, cookie: String): Response {
        val origin = runCatching {
            val parsed = URL(candidate.url)
            "${parsed.protocol}://${parsed.authority}"
        }.getOrDefault(KB_HOST)

        val connection = (URL(candidate.url).openConnection() as HttpURLConnection).apply {
            requestMethod = candidate.method
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            // 学习通对未登录请求是 302 到 passport，这里不跟随，直接看状态码更像真相
            instanceFollowRedirects = false
            setRequestProperty("Cookie", cookie)
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Accept", "application/json, text/javascript, text/html;q=0.9")
            setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9")
            // 否则 /pc/ 前缀的过滤器会返回 302 HTML 而不是 JSON 信封
            setRequestProperty("X-Requested-With", "XMLHttpRequest")
            setRequestProperty("Referer", "$origin/pc/curriculum/index")
            if (candidate.method != "GET") {
                doOutput = true
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            }
        }

        try {
            if (candidate.method != "GET" && candidate.form.isNotEmpty()) {
                val payload = candidate.form.entries.joinToString("&") { (k, v) ->
                    URLEncoder.encode(k, "UTF-8") + "=" + URLEncoder.encode(v, "UTF-8")
                }
                connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            }

            val code = connection.responseCode
            val stream: InputStream? = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.use { readAll(it) }.orEmpty()
            Log.d(TAG, "${candidate.method} ${candidate.url} -> $code (${body.length} chars)")
            if (body.isNotEmpty() && body.trimStart().startsWith("{")) {
                Log.d(TAG, "响应片段：" + body.take(300))
            }
            return Response(code, body)
        } finally {
            connection.disconnect()
        }
    }

    private fun readAll(stream: InputStream): String {
        val buffer = ByteArrayOutputStream()
        val chunk = ByteArray(8 * 1024)
        while (buffer.size() < MAX_BODY_BYTES) {
            val read = stream.read(chunk)
            if (read < 0) break
            buffer.write(chunk, 0, read)
        }
        // 学习通部分页面是 GBK，但 JSON 接口都是 UTF-8；这里按 UTF-8 解，非 UTF-8 的部分会变乱码但不影响 JSON 结构
        return buffer.toString("UTF-8")
    }

    // ------------------------------------------------------------------ 判定

    /** 登录页抓完 Cookie 也要用同一套判定，所以放开到包内可见，避免两处实现漂移。 */
    internal fun extractUid(cookie: String): String? {
        for (key in arrayOf("_uid", "UID", "uid")) {
            val marker = "$key="
            var index = cookie.indexOf(marker)
            while (index >= 0) {
                // 保证是独立的 key，不是 "x_uid=" 这种后缀匹配
                if (index == 0 || cookie[index - 1] == ';' || cookie[index - 1] == ' ') {
                    val value = cookie.substring(index + marker.length).substringBefore(';').trim()
                    if (value.isNotEmpty()) return value
                }
                index = cookie.indexOf(marker, index + marker.length)
            }
        }
        return null
    }

    /** 学习通未登录时不同域名的话术不一样：kb 是「用户信息异常」，mooc1 是「请重新登录」。 */
    private fun isAuthFailure(body: String): Boolean {
        if (body.isBlank()) return false
        val text = body.take(2000)
        if (text.contains("请重新登录") || text.contains("用户信息异常")) return true
        // result 可能是数字 0 也可能是字符串 "0"，两种都要认
        return Regex(""""result"\s*:\s*"?0"?""").containsMatchIn(text) &&
            (text.contains("请登录") || text.contains("重新登录") || text.contains("用户信息异常"))
    }
}
