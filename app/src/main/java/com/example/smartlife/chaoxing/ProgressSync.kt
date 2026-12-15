package com.example.smartlife.chaoxing

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.smartlife.model.CourseProgress
import com.example.smartlife.model.ExamItem
import com.example.smartlife.model.WorkItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONTokener
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.coroutines.resume

/**
 * 课程进度 / 作业 / 考试抓取。
 *
 * 为什么必须走 WebView 而不是直连接口：作业页和考试页的地址里带 `enc`/`openc`，
 * 是页面 JS 点导航时现场算出来的，省掉直连会得到「无权限的操作！」。
 * 所以只能真的把课程首页加载出来、点一下侧边栏、再读 iframe 的 src。
 *
 * 只能在**前台 Activity** 里跑：WebView 需要真实的窗口环境，用 applicationContext
 * 建出来的实例做 JS 交互会静默失败（也不许往 Manifest 里加隐藏 Activity）。
 */
class ProgressSync(private val context: Context) {

    /** 当前等待的页面加载完成回调，由 [WebViewClient.onPageFinished] 唤醒。 */
    private var waiter: ((Boolean) -> Unit)? = null

    /** 本轮是否撞上登录墙（302 到 passport）。 */
    private var sawLoginWall = false

    /** 上一次页面加载失败的原因，用来给用户一句能看懂的话（断网 / 超时 / 取不到 DOM）。 */
    private var lastLoadError: String? = null

    /**
     * 正在等的那次导航（[loadHtml] 发起时写入）。
     *
     * `WebViewClient` 的回调是全局的，一次超时后它的 `onPageFinished` 仍会迟到；
     * 如果不比对地址，这条迟到的回调会把**下一次** `loadHtml` 的等待立刻唤醒，
     * 于是每个候选地址都秒回一个 `about:blank` 空文档。
     */
    private var pendingUrl: String? = null

    suspend fun sync(
        cookie: String,
        courseIds: List<String>,
        termStart: LocalDate?,
        onProgress: (done: Int, total: Int, courseName: String) -> Unit = { _, _, _ -> }
    ): ProgressResult {
        val activity = findActivity(context)
            ?: return ProgressResult.Failure("课程进度同步需要在前台界面里进行")
        sawLoginWall = false
        lastLoadError = null

        val state = Scrape(courseIds, termStart, onProgress)
        withContext(Dispatchers.Main.immediate) {
            val view = createWebView(activity)
            if (view == null) {
                state.warn("网页视图创建失败，无法抓取课程进度")
            } else {
                try {
                    // 总超时只是保险丝：超时后 state 里已抓到的部分照样返回，不整批丢弃
                    val finished = withTimeoutOrNull(TOTAL_TIMEOUT_MS) {
                        runScrape(view, cookie, state)
                        true
                    } ?: false
                    if (!finished) {
                        // 以前超时后什么提示都不留，结果界面上只剩一句「没有抓到任何课程进度」，
                        // 根本分不清是没登录、页面打不开还是单纯跑太久。超时必须留下原因。
                        state.warn(
                            "抓取超时（" + (TOTAL_TIMEOUT_MS / 1000) + " 秒），只拿到了前一部分课程"
                        )
                        Log.w(TAG, "总超时：已拿到 " + state.courses.size + " 门课程")
                    }
                    if (state.loads >= MAX_LOADS) {
                        state.warn("页面请求已达上限 " + MAX_LOADS + " 次，剩余课程未抓取")
                    }
                } catch (e: SecurityException) {
                    state.warn("网页视图权限不足：" + (e.message ?: e.javaClass.simpleName))
                } catch (e: RuntimeException) {
                    state.warn("抓取中断：" + (e.message ?: e.javaClass.simpleName))
                } catch (e: LinkageError) {
                    state.warn("抓取中断：" + (e.message ?: e.javaClass.simpleName))
                } finally {
                    destroyWebView(view, activity)
                }
            }
        }
        return state.toResult()
    }

    // ------------------------------------------------------------------ 抓取主流程

    private suspend fun runScrape(view: WebView, cookie: String, state: Scrape) {
        applyCookie(cookie)

        // 课程列表页：一次拿到全部课程的 clazzId / cpi 和任务点进度
        val catalog = state.catalog
        loadCourseCatalog(view, state, catalog)

        // 以**本次抓到的课程清单**为准，不能拿上次存下来的 courseIds 当上限：
        // 之前这里写的是「有旧 courseIds 就只用旧的」，结果第一次抓到 5 门之后，
        // 以后每次同步都只重抓那 5 门 —— 课程数量永远涨不上去（真机反馈的「数量还是没变」）。
        // 只有清单抓不到时才退回旧 id 列表，至少还能把已知课程的进度刷新一遍。
        val targets = if (catalog.isNotEmpty()) catalog.keys.toList() else state.courseIds
        if (targets.isEmpty()) {
            state.warn("没有可抓取的课程")
            return
        }

        state.total = targets.size
        for ((index, courseId) in targets.withIndex()) {
            if (state.loads >= MAX_LOADS) break
            val base = catalog[courseId]
            val name = base?.name.orEmpty()
            state.progress(index, name)
            val scraped = scrapeCourse(view, state, courseId, base)
            if (scraped != null) state.courses.add(scraped)
            state.progress(index + 1, name)
        }
    }

    /**
     * 打开课程列表页，把解析出的课程填进 [catalog]。
     *
     * 这里要防三件事，都是真机上实际踩过的：
     * 1. 不同账号/客户端拿到的课程列表入口不一样，单试一个地址太脆。所以按候选地址逐个重试，
     *    带 `s=` 的排前面（它就是当前会话的入口，能省一次跳转），不带参数的作为兜底。
     *    注意：`s=` 换成无效值实测页面依然完整，所以**不要**把「地址失效」当作解析失败的解释。
     * 2. 课程卡片是页面 JS 渲染或异步补上的，`onPageFinished` 到时 DOM 可能还是空的。
     *    所以拿到 HTML 后先轮询等 `input.courseId` 出现，再读整页。
     * 3. 解析不出时不能只说「结构有变」，得把「页面多大、有几张卡片、落在哪个地址」
     *    一起报上去，否则用户和我们都不知道是没登录、地址失效还是真改版了。
     */
    private suspend fun loadCourseCatalog(
        view: WebView,
        state: Scrape,
        catalog: HashMap<String, CourseProgress>
    ) {
        val diagnostics = ArrayList<String>()
        // 第一步：拿移动版课程列表。它是**静态 HTML**（一次返回全部课程，实测 10 门、
        // 7605 字节），没有懒加载、不用滚动，是整个 App 里唯一能稳定拿到完整名单的来源。
        // 桌面版课程列表页是虚拟列表，滚也滚不全，真机上反复只抓到 4~5 门 —— 所以名单以这里为准。
        val phone = loadPhoneCatalog(view, state, diagnostics)

        // 移动版名单一拿到就先填进 catalog：后面补任务点进度要花不少时间，
        // 万一整轮超时被掐断，至少已抓到的课程不会跟着蒸发（真机上出现过 10 门变 0 门）。
        for (course in phone) catalog[course.courseId] = course

        // 第二步：仍然抓桌面版页面，但只用来补「任务点进度」这类移动版接口不给的字段。
        // 不在第一个「能解析出东西」的地址上就收工：每个候选地址都试，取条数最多的那一份。
        var best: List<CourseProgress> = emptyList()
        var bestHost = ""
        var bestChars = 0

        for (url in COURSE_LIST_URLS) {
            if (!state.reserve()) {
                diagnostics.add("请求已达上限，课程列表没试完")
                break
            }
            val html = loadHtml(view, url)
            if (html == null) {
                val why = lastLoadError ?: "原因未知"
                diagnostics.add(shortHost(url) + "打不开（" + why + "）")
                continue
            }
            val found = collectCoursesByScrolling(
                view,
                url,
                html,
                // 已经有移动版名单时，桌面版只用来补进度数字，不必把 20 屏全滚完
                // （每个地址最多 20 屏 × 0.5 秒，四个地址就是 40 秒，足以把整轮拖超时）
                maxSteps = if (phone.isNotEmpty()) PROGRESS_SCROLL_STEPS else LAZY_SCROLL_STEPS
            )
            val ready = readOuterHtml(view) ?: html
            Log.i(
                TAG,
                "课程列表 " + shortHost(url) + "：" + found.size + " 门（" +
                    ready.length + " 字符，" + countCourseCards(ready) + " 张卡）"
            )
            if (found.isEmpty()) {
                // 解析不出时把现场留档：用户的手机上页面长什么样，我们这边看不到
                dumpFailedPage(url, html, ready)
                diagnostics.add(
                    shortHost(url) + "里没有课程卡片（" + ready.length + " 字符，" +
                        countCourseCards(ready) + " 张卡）"
                )
                continue
            }
            if (found.size > best.size) {
                best = found
                bestHost = shortHost(url)
                bestChars = ready.length
            }
            // 名单已经由移动版接口拿到时，桌面版只要拿到一份能补进度的页面就够了：
            // 四个候选地址每个都加载 + 滚动，足以把整轮拖到超时。
            if (phone.isNotEmpty() && found.isNotEmpty()) break
        }

        // 第三步：合并。名单以移动版为准（它全），桌面版只补进度数字。
        // 如果移动版没拿到（接口变了 / 没登录），就退回桌面版的结果。
        if (phone.isNotEmpty()) {
            for (course in phone) catalog[course.courseId] = course
            for (course in best) {
                val old = catalog[course.courseId] ?: continue
                catalog[course.courseId] = old.mergeFrom(course)
            }
            Log.i(TAG, "课程清单采用移动版：" + catalog.size + " 门")
            return
        }
        if (best.isNotEmpty()) {
            for (course in best) catalog[course.courseId] = course
            Log.i(TAG, "课程列表采用 " + bestHost + " 的结果：" + best.size + " 门（" + bestChars + " 字符）")
            return
        }
        // 报给用户的话要能指导下一步：光说「结构有变」他不知道该干什么
        state.warn(
            "没抓取到课程列表（" + diagnostics.joinToString("；") +
                "）。已把页面留档到 progressdump 目录，发回来就能定位。"
        )
    }

    /**
     * 抓移动版课程列表（`/course/phone/courselistdata`）。
     *
     * 用户实测这个接口一次返回账号下全部课程（10 门），包括桌面版抓不到的那几门。
     * `type=2` 是「我学的课」，`type=1` 是「我教的课」，两个都试一遍，按 courseId 合并。
     * 失败只记进 [diagnostics]，不打断后续的桌面版抓取。
     */
    private suspend fun loadPhoneCatalog(
        view: WebView,
        state: Scrape,
        diagnostics: MutableList<String>
    ): List<CourseProgress> {
        val merged = LinkedHashMap<String, CourseProgress>()
        for (url in PHONE_LIST_URLS) {
            if (!state.reserve()) break
            val html = loadHtml(view, url)
            if (html == null) {
                diagnostics.add("移动版课程列表打不开（" + (lastLoadError ?: "原因未知") + "）")
                continue
            }
            val found = ProgressParser.parsePhoneCourseList(html)
            Log.i(TAG, "移动版课程列表 " + shortHost(url) + "?type=" + phoneTypeOf(url) + "：" + found.size + " 门（" + html.length + " 字符）")
            for (course in found) {
                val old = merged[course.courseId]
                merged[course.courseId] = if (old == null) course else old.mergeFrom(course)
            }
        }
        return merged.values.toList()
    }

    private fun phoneTypeOf(url: String): String =
        url.substringAfter("type=", "?").substringBefore('&')

    /**
     * 边滚边收：每滚一屏就解析一次，按 `courseId` 累加合并。
     *
     * 为什么不能「滚到底 → 滚回顶部 → 解析一次」：课程列表是懒加载的，
     * 已经滚出视口的卡片会被回收（虚拟列表），滚回顶部后底部的卡片就不在 DOM 里了。
     * 上一版正是这么写的，结果真机上反而从 5 门掉到 4 门 —— 越修越少。
     *
     * 累加合并还有一个好处：分屏视图、横向卡片流之类只看得到一部分的排版，
     * 多滚几屏就能拼齐。合并时保留先拿到的非空字段，后拿到的只补空缺。
     */
    private suspend fun collectCoursesByScrolling(
        view: WebView,
        url: String,
        initialHtml: String?,
        maxSteps: Int = LAZY_SCROLL_STEPS
    ): List<CourseProgress> {
        val merged = LinkedHashMap<String, CourseProgress>()

        fun absorb(html: String?) {
            if (html.isNullOrBlank()) return
            // 两种解析都跑，结果合并：
            // 严格解析（靠 input.courseId 锚点）能带任务点进度，但锚点缺失时会漏课；
            // 兜底解析（靠「进入课程」链接）一定能看到所有课，只是没有进度。
            // 只在前者返回空时才试后者是不够的 —— 真机上出现过前者返回 4 门、
            // 后者能返回 10 门的情况，那种「部分成功」最容易被漏掉。
            for (course in ProgressParser.parseCourseList(html)) {
                val old = merged[course.courseId]
                merged[course.courseId] = if (old == null) course else old.mergeFrom(course)
            }
            for (course in ProgressParser.parseCourseListLoose(html)) {
                val old = merged[course.courseId]
                // 兜底结果没有进度，合并时永远让它补空缺，不能覆盖严格解析的数字
                merged[course.courseId] = if (old == null) course else old.mergeFrom(course)
            }
        }

        // 首屏可能还没渲染完：等卡片出现再读第一次
        waitForCourseCards(view)
        absorb(readOuterHtml(view) ?: initialHtml)

        // 逐屏往下滚，每屏都读一次。滚动距离按可视高度算，比按整页高度分 6 段稳：
        // 整页高度会随懒加载变长，用固定份数会跳着滚、漏掉中间的屏。
        val stepJs = "(function(){var d=document.documentElement||document.body;" +
            "var vh=window.innerHeight||600;" +
            "var y=(window.pageYOffset||d.scrollTop||0)+vh*0.8;" +
            "window.scrollTo(0,y);" +
            "return String(y)+'/'+String(d.scrollHeight);})()"
        var lastScroll = ""
        var stable = 0
        for (pass in 0 until maxSteps) {
            val scroll = evaluate(view, stepJs)?.trim().orEmpty()
            delay(NAV_POLL_MS * 2)
            waitForCourseCards(view)
            absorb(readOuterHtml(view))

            // 滚不动了（已经到底）就再给两轮机会，之后退出，别白等
            if (scroll == lastScroll) {
                stable++
                if (stable >= 2) break
            } else {
                stable = 0
            }
            lastScroll = scroll
        }

        // 尾部可能有行「查看更多 / 加载更多」，点一下再收一轮
        val moreJs = "(function(){var a=document.querySelectorAll('div,a,span');" +
            "for(var i=0;i<a.length;i++){var t=(a[i].textContent||'').trim();" +
            "if(t==='查看更多'||t==='加载更多'||t==='显示更多'){a[i].click();return '1';}}" +
            "return '0';})()"
        if (evaluate(view, moreJs)?.trim() == "1") {
            delay(NAV_POLL_MS * 4)
            waitForCourseCards(view)
            absorb(readOuterHtml(view))
        }

        // 补一次从当前视口位置起的全量读取：滚动过程中最后那屏可能没读全
        absorb(readOuterHtml(view))
        if (merged.isEmpty()) {
            Log.w(TAG, "滚动收集没有拿到课程：" + shortHost(url))
        } else {
            Log.i(TAG, "滚动收集课程：" + merged.size + " 门，来自 " + shortHost(url))
        }
        // 收完把页面还原到顶部，避免影响后续在同一 WebView 上点侧边栏
        runCatching { evaluate(view, "window.scrollTo(0,0);String(1)") }
        return merged.values.toList()
    }

    /** 合并同一门课的两份解析结果：先到者优先，后者只补空字段。 */
    private fun CourseProgress.mergeFrom(other: CourseProgress): CourseProgress = CourseProgress(
        courseId = courseId,
        clazzId = clazzId.ifBlank { other.clazzId },
        cpi = cpi.ifBlank { other.cpi },
        name = name.ifBlank { other.name },
        teacher = teacher.ifBlank { other.teacher },
        donePoints = if (totalPoints > 0) donePoints else other.donePoints,
        totalPoints = if (totalPoints > 0) totalPoints else other.totalPoints,
        works = if (works.isNotEmpty()) works else other.works,
        exams = if (exams.isNotEmpty()) exams else other.exams,
        tasks = if (tasks.isNotEmpty()) tasks else other.tasks
    )

    /** 等课程卡片出现：DOM 是 JS 补上去的，`onPageFinished` 不代表已经渲染完。 */
    private suspend fun waitForCourseCards(view: WebView) {
        val limit = System.currentTimeMillis() + CARD_WAIT_MS
        while (System.currentTimeMillis() < limit) {
            val count = evaluate(view, "String(document.querySelectorAll('input.courseId').length)")
                ?.trim()?.toIntOrNull()
            if (count != null && count > 0) return
            delay(NAV_POLL_MS)
        }
    }

    /** 诊断用：数一下 HTML 里有几张课程卡片（`input.courseId` 是最稳的锚点）。 */
    private fun countCourseCards(html: String): Int {
        val marker = "class=\"courseId\""
        var index = html.indexOf(marker)
        var count = 0
        while (index >= 0) {
            count++
            index = html.indexOf(marker, index + marker.length)
        }
        return count
    }

    private fun shortHost(url: String): String = url.substringAfter("://").substringBefore('/')

    /**
     * 解析不出课程时把页面原样留档。
     *
     * 用户手机上页面到底长什么样，我们这边看不见，只能靠他把文件发回来。
     * 存到应用私有外部目录（卸载即清），文件名带时间戳，最多留 3 份，避免越积越多。
     * 只存 HTML，不含 Cookie，随文件头一并写清楚。
     */
    private fun dumpFailedPage(url: String, raw: String?, ready: String?) {
        runCatching {
            val base = context.getExternalFilesDir(null) ?: context.filesDir
            val dir = java.io.File(base, "progressdump")
            dir.mkdirs()
            val stamp = java.time.LocalDateTime.now()
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
            val file = java.io.File(dir, "course-list-$stamp.html")
            val header = buildString {
                append("<!-- 课程列表页抓取失败时的现场留档\n")
                append("URL: ").append(url).append('\n')
                append("时间: ").append(stamp).append('\n')
                append("onPageFinished 时的长度: ").append(raw?.length ?: -1).append('\n')
                append("等待卡片后的长度: ").append(ready?.length ?: -1).append('\n')
                append("courseId 锚点数量: ").append(ready?.let { countCourseCards(it) } ?: -1).append('\n')
                append("说明: 只含页面 HTML，不含 Cookie。\n")
                append("-->\n")
            }
            file.writeText(header + (ready ?: raw).orEmpty())
            // 只保留最近 3 份
            dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(3)?.forEach { it.delete() }
            Log.w(TAG, "课程列表解析失败，已留档：" + file.absolutePath)
        }.onFailure {
            Log.w(TAG, "留档失败：" + (it.message ?: it.javaClass.simpleName))
        }
    }

    private suspend fun scrapeCourse(
        view: WebView,
        state: Scrape,
        courseId: String,
        base: CourseProgress?
    ): CourseProgress? {
        val homeUrl = homeUrlOf(courseId, base)
        if (!state.reserve()) return null
        val home = loadHtml(view, homeUrl)
        if (home == null) {
            state.warn("「" + displayName(base, courseId) + "」课程首页打不开")
            return base
        }

        val works = ArrayList<WorkItem>()
        val exams = ArrayList<ExamItem>()
        val tasks = ArrayList<WorkItem>()

        // 三个入口必须在课程首页上一次性点完：一旦 loadUrl 了作业列表或作业详情，
        // 当前文档就换掉了，侧边栏 span.nav_content 不存在，再点「考试」会静默失败。
        val workFrame = openNavFrame(view, state, "作业", "work/list")
        val examFrame = openNavFrame(view, state, "考试", "exam-list")
        val taskFrame = openNavFrame(view, state, "任务", "stuActiveList")

        if (workFrame == null) {
            state.warn("「" + displayName(base, courseId) + "」没拿到作业列表地址")
        } else if (state.reserve()) {
            val workHtml = loadHtml(view, workFrame)
            if (workHtml == null) {
                state.warn("「" + displayName(base, courseId) + "」作业列表没打开")
            } else {
                works.addAll(ProgressParser.parseWorkList(workHtml, courseId, displayName(base, courseId)))
            }
        }

        // 有些课的「作业」页是空的（实测 Python程序设计），作业挂在「任务」页上；
        // 这里只在作业为空时去取任务，避免每门课都多花一次请求。
        if (works.isEmpty() && taskFrame != null && state.reserve()) {
            val taskHtml = loadHtml(view, taskFrame)
            if (taskHtml != null) {
                tasks.addAll(
                    ProgressParser.parseTaskList(taskHtml, courseId, displayName(base, courseId))
                )
            }
        }

        if (examFrame == null) {
            state.warn("「" + displayName(base, courseId) + "」没拿到考试列表地址")
        } else if (state.reserve()) {
            val examHtml = loadHtml(view, examFrame)
            if (examHtml == null) {
                state.warn("「" + displayName(base, courseId) + "」考试列表没打开")
            } else {
                exams.addAll(
                    ProgressParser.parseExamList(
                        examHtml, courseId, displayName(base, courseId), LocalDateTime.now()
                    )
                )
            }
        }

        // 作业详情页只有「未交」的才值得花一次请求：待批阅/已完成都不用催
        val fallbackYear = LocalDate.now().year
        for ((index, work) in works.withIndex()) {
            if (!work.undone || work.taskUrl.isBlank()) continue
            if (state.loads >= MAX_LOADS) {
                state.warn("页面请求达到上限，剩下的作业截止时间没查")
                break
            }
            if (!state.reserve()) break
            val detail = loadHtml(view, work.taskUrl) ?: continue
            val due = ProgressParser.parseWorkDeadline(detail, state.termStart, fallbackYear)
            if (due != null) works[index] = work.copy(dueAt = due)
        }

        val seed = base ?: CourseProgress(courseId = courseId, name = "")
        return seed.copy(works = works, exams = exams, tasks = tasks)
    }

    /**
     * 点侧边栏的 [label]，等 iframe 的 src 变成含 [marker] 的地址。
     *
     * 之所以要等而不是直接拼地址：`enc`/`openc` 是点击时现算的，拼不出来。
     */
    private suspend fun openNavFrame(
        view: WebView,
        state: Scrape,
        label: String,
        marker: String
    ): String? {
        val clicked = evaluate(view, navClickJs(label))
        if (clicked != "1") {
            Log.w(TAG, "侧边栏没找到「" + label + "」入口")
            return null
        }
        val limit = System.currentTimeMillis() + NAV_WAIT_MS
        while (System.currentTimeMillis() < limit) {
            val src = evaluate(view, iframeSrcJs(marker))
            if (!src.isNullOrBlank() && src.startsWith("http")) return src
            delay(NAV_POLL_MS)
        }
        Log.w(TAG, "等 iframe 超时：$marker")
        return null
    }

    /** 打开 [url] 并等 `onPageFinished`，再读整页 outerHTML。失败返回 null 并记账。 */
    private suspend fun loadHtml(view: WebView, url: String): String? {
        if (sawLoginWall) return null
        lastLoadError = null
        val arrived = CompletableDeferred<Boolean>()
        pendingUrl = url
        waiter = { ok -> if (!arrived.isCompleted) arrived.complete(ok) }
        val launched = runCatching { view.loadUrl(url) }.isSuccess
        if (!launched) {
            waiter = null
            pendingUrl = null
            lastLoadError = "地址无效"
            Log.w(TAG, "loadUrl 失败：$url")
            return null
        }
        val finished = withTimeoutOrNull(PAGE_TIMEOUT_MS) { arrived.await() }
        waiter = null
        pendingUrl = null
        // 撞上登录墙时页面是 passport，取回来也解析不出东西，直接放过
        if (sawLoginWall) return null
        if (finished != true) {
            // 必须掐掉这次导航：否则它的 onPageFinished 会迟到，把**下一次** loadHtml 的等待
            // 立刻唤醒，后面每个候选地址都秒回一个 about:blank 空文档（长度 39），
            // 表现为「三个地址全部解析失败」。
            runCatching { view.stopLoading() }
            if (lastLoadError == null) lastLoadError = "等了 " + (PAGE_TIMEOUT_MS / 1000) + " 秒没加载完"
            Log.w(TAG, "页面加载超时：$url")
            return null
        }
        // onPageFinished 只说明「有某一页加载完了」，不保证就是刚请求的那一页。
        // 用 location.href 复核一次，把 about:blank / 上一次残留的页面挡掉。
        val href = readHref(view)
        if (href == null || !href.startsWith("http")) {
            lastLoadError = "页面没有真正打开（当前地址 " + (href ?: "读不到") + "）"
            Log.w(TAG, "页面地址异常：" + (href ?: "null") + "，期望 $url")
            return null
        }
        val html = readOuterHtml(view)
        // 「页面打开了但取不回 HTML」和「页面根本没打开」是两种故障，日志要能分开
        if (html == null) {
            if (lastLoadError == null) lastLoadError = "页面已打开但读不出内容"
            Log.w(TAG, "页面已加载但取不回 HTML：$url")
        }
        return html
    }

    /**
     * 分批取回整页 HTML。
     *
     * evaluateJavascript 一次回传两百多 KB 的字符串会撑爆 binder，
     * 所以先问长度，再按 [CHUNK_CHARS] 切片取。
     */
    /**
     * 判断这次 `onPageFinished` 是不是我们在等的那一次。
     *
     * 不比对地址就会被迟到的回调骗：`loadUrl` 超时后那次导航仍会完成，
     * 它的 `onPageFinished` 落到下一次 `loadHtml` 的 waiter 上，
     * 于是读到 `about:blank`。学习通会给页面加查询参数、也会 302，
     * 所以不比全等，只要求同源 + 路径前缀一致。
     */
    private fun looksLikeArrival(finishedUrl: String?, expected: String?): Boolean {
        if (expected.isNullOrBlank()) return true
        val arrived = finishedUrl.orEmpty()
        if (arrived.isBlank() || !arrived.startsWith("http")) return false
        val hostA = arrived.substringAfter("://").substringBefore('/')
        val hostE = expected.substringAfter("://").substringBefore('/')
        if (!hostA.equals(hostE, ignoreCase = true)) return false
        val pathA = arrived.substringAfter("://").substringAfter('/', "").substringBefore('?')
        val pathE = expected.substringAfter("://").substringAfter('/', "").substringBefore('?')
        return pathA.startsWith(pathE) || pathE.startsWith(pathA)
    }

    /** 读当前文档地址，用来确认 WebView 真的停在我们请求的那一页上。 */
    private suspend fun readHref(view: WebView): String? =
        evaluate(view, "String(window.location.href)")?.trim()?.takeIf { it.isNotEmpty() && it != "null" }

    private suspend fun readOuterHtml(view: WebView): String? {
        val length = evaluate(view, "String(document.documentElement.outerHTML.length)")
            ?.trim()?.toIntOrNull() ?: return null
        if (length <= 0) return null
        if (length > MAX_HTML_CHARS) {
            Log.w(TAG, "页面过大，已截断：" + length)
        }
        val cap = minOf(length, MAX_HTML_CHARS)
        val builder = StringBuilder(cap)
        var offset = 0
        while (offset < cap) {
            val end = minOf(offset + CHUNK_CHARS, cap)
            val chunk = evaluate(
                view,
                "(document.documentElement.outerHTML||'').substring($offset,$end)"
            ) ?: return null
            builder.append(chunk)
            offset = end
        }
        return builder.toString()
    }

    private suspend fun evaluate(view: WebView, script: String): String? =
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
        }?.let { decodeJsString(it) }

    /** evaluateJavascript 回来的是 JSON 字面量，字符串要按 JSON 规则解转义。 */
    private fun decodeJsString(raw: String?): String? {
        if (raw == null) return null
        val text = raw.trim()
        if (text.isEmpty() || text == "null" || text == "undefined") return null
        return runCatching { JSONTokener(text).nextValue() as? String }.getOrNull()
    }

    // ------------------------------------------------------------------ WebView 生命周期

    private fun createWebView(activity: Activity): WebView? {
        return runCatching {
            val view = WebView(activity)
            view.settings.javaScriptEnabled = true
            view.settings.domStorageEnabled = true
            view.settings.userAgentString = UA
            // 只要 HTML 结构，图片/样式不必下载，省流量也省时间
            view.settings.blockNetworkImage = true
            view.webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                    super.onPageStarted(view, url, favicon)
                    // 学习通未登录时 302 到 passport：不必等整页加载完，立刻结束等待
                    if (url.orEmpty().contains("passport2.chaoxing.com")) {
                        sawLoginWall = true
                        Log.w(TAG, "被重定向到登录页：" + url)
                        waiter?.invoke(false)
                    }
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    // onPageFinished 是全局回调：上一次超时导航的完成事件会迟到，
                    // 把**下一次** loadHtml 的等待提前唤醒，于是读到的是 about:blank。
                    // 所以只认「地址对得上且不是空白页」的那一次。
                    if (!looksLikeArrival(url, pendingUrl)) {
                        Log.d(TAG, "忽略无关的 onPageFinished：$url（在等 $pendingUrl）")
                        return
                    }
                    waiter?.invoke(true)
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    super.onReceivedError(view, request, error)
                    // 只有主文档失败才算这次加载失败，子资源 404 不影响取 HTML
                    if (request?.isForMainFrame == true) {
                        // 断网时 onPageFinished 根本不会来，这条日志是真机定位的唯一线索
                        val desc = error?.description?.toString().orEmpty()
                        val code = error?.errorCode ?: 0
                        lastLoadError = "网络错误 " + code + (if (desc.isBlank()) "" else " " + desc)
                        Log.w(TAG, "加载失败：" + request.url + " 错误 " + code + " " + desc)
                        waiter?.invoke(false)
                    }
                }
            }
            // 挂进当前窗口：完全不挂载的 WebView 有些 ROM 会节流 JS 定时器
            val parent = activity.window?.decorView as? ViewGroup
            parent?.addView(
                view,
                ViewGroup.LayoutParams(1, 1)
            )
            view.alpha = 0f
            view.isClickable = false
            view.isFocusable = false
            view
        }.onFailure { Log.w(TAG, "创建网页视图失败：" + (it.message ?: it.javaClass.simpleName)) }
            .getOrNull()
    }

    private fun destroyWebView(view: WebView, activity: Activity) {
        runCatching {
            (view.parent as? ViewGroup)?.removeView(view)
            view.stopLoading()
            view.webViewClient = WebViewClient()
            view.loadUrl("about:blank")
            view.destroy()
        }.onFailure { Log.w(TAG, "释放网页视图失败：" + (it.message ?: it.javaClass.simpleName)) }
        // decorView 上残留 0 尺寸子 View 会让部分机型排版抖动，保险起见再刷一次
        runCatching { activity.window?.decorView?.requestLayout() }
    }

    /**
     * 把登录 Cookie 写进 WebView 的 CookieManager。
     *
     * 两条硬要求：
     * 1. 必须逐条 `k=v` 调用：`setCookie` 的第二个参数按 `Set-Cookie` 值解析，
     *    只把**第一段**当 Cookie，后面 `;` 分隔的段会被当成属性丢掉
     *    （`_uid=...` 会被当成未知属性）。整串一次传进去等于只设置了第一个 Cookie。
     * 2. **已经登录过就不要覆盖**：用户走 [com.example.smartlife.chaoxing.LoginActivity] 登录时，
     *    CookieManager 里存的是刚发下来的新 Cookie；SessionStore 里那份可能是几小时前存的，
     *    拿旧值盖上去会把还能用的会话顶掉。
     */
    private fun applyCookie(cookie: String) {
        if (cookie.isBlank()) return
        runCatching {
            val manager = CookieManager.getInstance()
            manager.setAcceptCookie(true)
            val pairs = cookie.split(';')
                .map { it.trim() }
                .filter { it.contains('=') && !it.startsWith('=') }
            var written = 0
            for (host in COOKIE_HOSTS) {
                val live = manager.getCookie(host).orEmpty()
                // 这一域已经有完整的登录态（用户 id + 会话令牌），说明是刚登录的，别动它。
                // 只认 `_uid` 不够：过期后残留的 cookie 也会带 uid，那时反而需要写入新值。
                if (live.contains("_uid=") && live.contains("xxtenc=")) continue
                for (pair in pairs) {
                    manager.setCookie(host, pair)
                }
                written++
            }
            manager.flush()
            if (written == 0) {
                Log.i(TAG, "CookieManager 已有登录态，跳过写入")
            } else {
                Log.i(TAG, "已写入登录 Cookie：" + pairs.size + " 条 × " + written + " 个域名")
            }
        }.onFailure { Log.w(TAG, "写入 Cookie 失败：" + (it.message ?: it.javaClass.simpleName)) }
    }

    // ------------------------------------------------------------------ 辅助

    private fun homeUrlOf(courseId: String, base: CourseProgress?): String {
        val clazzId = base?.clazzId.orEmpty()
        val cpi = base?.cpi.orEmpty()
        if (clazzId.isBlank()) {
            return "https://mooc1.chaoxing.com/visit/stucoursemiddle?courseid=" + courseId + "&ismooc2=1&v=2"
        }
        val sb = StringBuilder("https://mooc1.chaoxing.com/visit/stucoursemiddle?courseid=")
        sb.append(courseId)
        sb.append("&clazzid=").append(clazzId)
        if (cpi.isNotBlank()) sb.append("&cpi=").append(cpi)
        sb.append("&ismooc2=1&v=2")
        return sb.toString()
    }

    private fun displayName(base: CourseProgress?, courseId: String): String {
        val name = base?.name.orEmpty()
        return name.ifBlank { courseId }
    }

    private fun findActivity(context: Context): Activity? {
        var current: Context? = context
        var guard = 0
        while (current != null && guard < 20) {
            if (current is Activity) return current
            current = (current as? ContextWrapper)?.baseContext
            guard++
        }
        return null
    }

    /** 抓取过程中的可变状态，超时中断时靠它保住已抓到的部分。 */
    private inner class Scrape(
        val courseIds: List<String>,
        val termStart: LocalDate?,
        val onProgress: (Int, Int, String) -> Unit
    ) {
        val courses = ArrayList<CourseProgress>()

        /**
         * 本次抓到的课程清单（课程列表页的结果）。
         *
         * 单独留着是为了超时兜底：整轮超时后哪怕一门课的作业都还没抓完，
         * 至少能把课程名单和进度交出去，不至于让界面显示「没有抓到任何课程进度」。
         */
        val catalog = LinkedHashMap<String, CourseProgress>()
        private val warnings = ArrayList<String>()
        var loads = 0
        var total = 0

        /** 占一次页面加载额度；超预算就返回 false，调用方不再发请求。 */
        fun reserve(): Boolean {
            if (loads >= MAX_LOADS) return false
            loads++
            return true
        }

        fun warn(message: String) {
            if (message.isNotBlank() && message !in warnings) warnings.add(message)
        }

        fun progress(done: Int, courseName: String) {
            runCatching { onProgress(done, total, courseName) }
        }

        fun toResult(): ProgressResult {
            // 被踢到 passport 就是没登录，这比「解析不出东西」更精确，优先报这个
            if (sawLoginWall) return ProgressResult.NotLoggedIn
            if (courses.isEmpty()) {
                // 整轮超时被掐断时，一门课的作业都还没抓完，但课程名单已经拿到了：
                // 把名单交出去，至少课程数与进度点是对的，别让界面报「没抓到任何课程」。
                if (catalog.isNotEmpty()) {
                    return ProgressResult.Success(
                        catalog.values.toList(),
                        System.currentTimeMillis(),
                        warnings.toList()
                    )
                }
                return if (warnings.isEmpty()) {
                    ProgressResult.Failure("没有抓到任何课程进度")
                } else {
                    ProgressResult.Failure(warnings.first())
                }
            }
            // 抓取中途超时时，只交出去「抓完的那几门」会让课程数凭空变少
            // （真机上出现过 10 门变 3 门）。所以把还没抓完的用课程清单里的条目补齐，
            // 它们没有作业/考试明细，但课程名、教师、任务点进度都在。
            val done = courses.mapNotNull { it.courseId.takeIf { id -> id.isNotBlank() } }
                .toSet()
            val filled = ArrayList<CourseProgress>(courses.size + catalog.size)
            filled.addAll(courses)
            for (course in catalog.values) {
                if (course.courseId !in done) filled.add(course)
            }
            return ProgressResult.Success(filled, System.currentTimeMillis(), warnings.toList())
        }
    }

    // ------------------------------------------------------------------ JS 片段

    private fun navClickJs(label: String): String =
        "(function(){var ns=document.querySelectorAll('span.nav_content');" +
            "for(var i=0;i<ns.length;i++){var t=(ns[i].textContent||'').replace(/\\s+/g,'');" +
            "if(t.indexOf('" + label + "')>=0){ns[i].click();return '1';}}return '0';})()"

    private fun iframeSrcJs(marker: String): String =
        "(function(){var fs=document.getElementsByTagName('iframe');" +
            "for(var i=fs.length-1;i>=0;i--){var s=fs[i].src||'';" +
            "if(s.indexOf('" + marker + "')>=0)return s;}return '';})()"

    private companion object {
        const val TAG = "ProgressSync"

        /**
         * 与 [com.example.smartlife.chaoxing.LoginActivity] 保持一致，避免同一个 Cookie jar 里
         * 两套 UA 混用。实测桌面 UA 与移动 UA 打开课程列表页得到的 HTML 完全相同
         * （都是 150094 字符、10 张 `input.courseId`），所以 UA 不是解析失败的原因。
         */
        const val UA =
            "Mozilla/5.0 (Linux; Android 13; Pixel 6) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

        /**
         * 课程列表页的候选地址，按优先级排列。
         *
         * 不带参数的地址也能返回完整列表（实测 150094 字符、10 张卡片），
         * 所以这里不放任何账号专属的 `s=` 会话参数。
         * `/mooc2-ans/...` 那条是另一种入口写法。
         *
         * 不要加 `https://i.chaoxing.com/base`：那是个人空间外壳页，课程卡片在它的 iframe 里，
         * 直接取外壳的 outerHTML 永远解析不出课程。
         */
        val COURSE_LIST_URLS = listOf(
            "https://mooc2-ans.chaoxing.com/visit/interaction",
            "https://mooc2-ans.chaoxing.com/mooc2-ans/visit/interaction",
            "https://mooc1.chaoxing.com/visit/interaction"
        )

        /**
         * 移动版课程列表接口（用户实测这个能一次列出账号下全部课程）。
         *
         * `type=2` 是「我学的课」、`type=1` 是「我教的课」，两个都试。
         * 它返回的是静态 HTML 片段（10 个 `<li courseid clazzid personid>`，7605 字节），
         * 没有懒加载，所以要拿完整名单只能靠它 —— 桌面版课程列表是虚拟列表，
         * 滚也滚不全（真机反复只抓到 4~5 门）。
         */
        val PHONE_LIST_URLS = listOf(
            "https://mooc1.chaoxing.com/mooc-ans/course/phone/courselistdata?courseFolderId=&isFiled=0&query=&type=2&queryFile=&fid=",
            "https://mooc1.chaoxing.com/mooc-ans/course/phone/courselistdata?courseFolderId=&isFiled=0&query=&type=1&queryFile=&fid="
        )

        val COOKIE_HOSTS = listOf(
            "https://mooc1.chaoxing.com",
            "https://mooc2-ans.chaoxing.com",
            "https://i.chaoxing.com",
            "https://passport2.chaoxing.com"
        )

        /** 课件详情页是整页 HTML，给的预算比其它页宽一些。 */
        const val PAGE_TIMEOUT_MS = 15_000L
        const val NAV_WAIT_MS = 8_000L
        /** 等课程卡片渲染出来的上限：列表页是 JS 填充的，实测 1~3 秒，给足余量。 */
        const val CARD_WAIT_MS = 6_000L

        /**
         * 课程列表最多往下滚几屏。
         *
         * 每屏大约滚 0.8 个可视高度，20 屏足够覆盖二十来门课的竖排列。
         * 滚不动时会提前退出，所以这个上限只是防死循环的保险。
         */
        const val LAZY_SCROLL_STEPS = 20

        /**
         * 已经有移动版名单时，桌面版页面最多滚几屏（只为补「任务点进度」）。
         *
         * 「滚 20 屏 × 4 个候选地址」在真机上会让整轮同步直接撞到总超时，
         * 结果一门课都没抓完 —— 这就是「明明接口能拿到 10 门，却提示没抓到任何课程」的来源。
         */
        const val PROGRESS_SCROLL_STEPS = 4

        const val NAV_POLL_MS = 250L
        const val EVAL_TIMEOUT_MS = 5_000L

        /**
         * 一轮同步的总时限。
         *
         * 10 门课每门至少 4 次页面加载（首页 / 作业 / 考试 / 任务），加上作业详情与课程列表，
         * 真机上跑满要两分钟上下；90 秒太紧，会稳定在中途被掐断（剩下时间一门都抓不完）。
         */
        const val TOTAL_TIMEOUT_MS = 180_000L

        /**
         * 单次同步的页面加载总量上限：超过就不再加课，避免用户等太久。
         *
         * 每门课基础要花 4 次（课程首页 + 作业 + 考试 + 未交作业详情），
         * 任务页为空时再多 1 次；40 次连 10 门课都撑不住，所以放到 60。
         */
        const val MAX_LOADS = 60

        /** 一次 evaluateJavascript 取回的字符数，避开 binder 传输上限。 */
        const val CHUNK_CHARS = 60_000

        /** 单页 HTML 上限，学习通整页实测 180 KB 左右，留足余量。 */
        const val MAX_HTML_CHARS = 2_000_000
    }
}

/** 课程进度抓取结果。与课表同步的 [com.example.smartlife.model.SyncResult] 分开，避免互相牵连。 */
sealed interface ProgressResult {
    data class Success(
        val courses: List<CourseProgress>,
        val at: Long,
        val warnings: List<String> = emptyList()
    ) : ProgressResult

    data object NotLoggedIn : ProgressResult

    data class Failure(val message: String) : ProgressResult
}
