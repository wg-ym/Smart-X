package com.example.smartlife.chaoxing

import com.example.smartlife.model.CourseProgress
import com.example.smartlife.model.ExamItem
import com.example.smartlife.model.WorkItem
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * 学习通「课程进度 / 作业 / 考试」页面的纯文本解析。
 *
 * 为什么不用 jsoup：本项目不引第三方依赖，而这几张页面要抠的东西很少，
 * 一个能正确配对嵌套标签的极简扫描器就够用。**关键是必须按整块切分**：
 * 课程卡片的 `div.btm-cover` 嵌在 `div.course-cover` 里层，如果按「下一个卡片起点」
 * 这类跨块正则在全文上配对，就会把隔壁课的任务点进度配到本课上（这是已经踩过的坑）。
 *
 * 本文件不碰任何 Android API，纯函数，本地 JVM 单测可以直接喂 HTML 字符串。
 */
internal object ProgressParser {

    // ------------------------------------------------------------------ 课程列表

    /**
     * 解析移动版课程列表（`/course/phone/courselistdata` 接口的返回，或
     * `/course/phone/courselisthead?passed=1` 页面里 Ajax 填进 `#courseList` 的 `<li>`）。
     *
     * 为什么单独做一条：桌面版课程列表页是懒加载 + 虚拟列表，滚也滚不全，
     * 真机上反复出现「只识别出 4~5 门，而账号下明明有 10 门」。移动版的这条接口
     * 一次把所有课以静态 `<li>` 返回（实测 10 门、7605 字节），没有懒加载，
     * 也不需要滚动，所以把它当作课程清单的**权威来源**。
     *
     * 结构（实测）：
     * ```html
     * <li courseid="261465925" clazzid="158361941" personid="570511780" ...>
     *   <div class="content"><dl class="content_dl">
     *     <dt class="courseName">人工智能应用基础</dt><dd>高源</dd>
     *   </dl></div>
     *   <div class="manage"><a class="exit" ...>退课</a></div>
     * </li>
     * ```
     * 这条接口**不给任务点进度**，所以 `donePoints/totalPoints` 留 0；
     * 进度由桌面版页面解析后合并进来（`ProgressSync` 里合并）。
     */
    fun parsePhoneCourseList(html: String): List<CourseProgress> {
        if (html.isBlank()) return emptyList()
        val out = ArrayList<CourseProgress>()
        val seen = HashSet<String>()
        for (item in Html.elements(html, "li")) {
            val attrs = item.attrs()
            // 只认带 courseid 与 clazzid 的 li：页面里别的列表项（文件夹、草稿）没有这两个属性
            val courseId = attrs["courseid"]?.trim().orEmpty()
            val clazzId = attrs["clazzid"]?.trim().orEmpty()
            if (courseId.isBlank() || clazzId.isBlank()) continue
            if (!seen.add(courseId)) continue
            out.add(
                CourseProgress(
                    courseId = courseId,
                    clazzId = clazzId,
                    cpi = attrs["personid"]?.trim().orEmpty(),
                    name = item.firstTextOf("dt", "courseName").orEmpty(),
                    teacher = item.firstTagText("dd").orEmpty()
                )
            )
        }
        return out
    }

    /**
     * 解析课程列表整页（`https://mooc2-ans.chaoxing.com/visit/interaction`）。
     *
     * @param base 目前不参与计算：课程卡片上只有「开课时间：2026-09-30～2028-09-30」
     *   这种区间文案，推导学期起始日不可靠。保留参数是为了调用方签名稳定。
     */
    fun parseCourseList(html: String, @Suppress("UNUSED_PARAMETER") base: LocalDate? = null): List<CourseProgress> {
        if (html.isBlank()) return emptyList()
        val out = ArrayList<CourseProgress>()
        val seen = HashSet<String>()
        for (card in Html.elements(html, "div")) {
            val tokens = card.classTokens()
            // 只认 class 里**独立成词**的 course：course-cover / course-info / course-list 都不是卡片
            if ("course" !in tokens) continue
            val courseId = card.firstAttrOf("input", "courseId", "value")
            if (courseId.isNullOrBlank()) continue
            if (!seen.add(courseId)) continue

            val clazzId = card.firstAttrOf("input", "clazzId", "value").orEmpty()
            val cpi = card.firstAttrOf("input", "curPersonId", "value").orEmpty()
            val name = card.firstAttrOf("span", "course-name", "title")
                ?: card.firstTextOf("span", "course-name")
                ?: ""
            val teacher = card.firstAttrOf("p", "color3", "title")
                ?: card.firstTextOf("p", "color3")
                ?: ""
            // 进度只在**本卡片自己的块内**找，绝不跨块配对
            val progress = PROGRESS.find(card.plain)
            val done = progress?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
            val total = progress?.groupValues?.getOrNull(2)?.toIntOrNull() ?: 0

            out.add(
                CourseProgress(
                    courseId = courseId,
                    clazzId = clazzId,
                    cpi = cpi,
                    name = Html.decode(name).trim(),
                    teacher = Html.decode(teacher).trim(),
                    donePoints = done,
                    totalPoints = total
                )
            )
        }
        return out
    }

    /**
     * 课程列表的**兜底**解析：不依赖 `input.courseId` 这个锚点。
     *
     * 为什么需要它：真机上曾经报「解析不出课程」，但把同一页面存下来人工看，
     * 卡片明明都在。锚点越具体越容易被版本差异打断（移动版/精简版可能根本不发这些
     * `input`），而「进入课程」的链接是全站唯一的必经之路，它一定在。
     *
     * 关键：**按块配对，不按顺序配对**。实测每门课在页面上有 2~3 条
     * `stucoursemiddle` 链接，只有其中一条所在的 `<a>` 块里同时带 `course-name`
     * （其余几条只有 id 没有名字）。所以必须逐个 `<a>` 块取出这一块自己的
     * id 与 name，一旦按「第 i 个 id 配第 i 个名字」去贴，只要页面多/少一个链接，
     * 后面所有课的名字就会整体错位——这正是真机上「点大学生健康教育却显示另一门课」的成因。
     *
     * 刻意**不解析任务点进度**：进度写在卡片块里，不保证和被选中的那条链接同块，
     * 按顺序配对会把隔壁课的进度安到这门课上（这个坑已经踩过）。宁可显示
     * 「这门课没有任务点进度」，也不能显示一个错的百分比。
     */
    fun parseCourseListLoose(html: String): List<CourseProgress> {
        if (html.isBlank()) return emptyList()
        val merged = LinkedHashMap<String, CourseProgress>()
        for (block in anchorBlocks(html)) {
            val query = COURSE_LINK.find(block)?.groupValues?.get(1) ?: continue
            val courseId = param(query, "courseid") ?: continue
            val nameMatch = COURSE_NAME.find(block)
            val teacherMatch = COURSE_TEACHER.find(block)
            val found = CourseProgress(
                courseId = courseId,
                clazzId = param(query, "clazzid").orEmpty(),
                cpi = param(query, "cpi").orEmpty(),
                name = nameMatch?.let { firstNonBlank(it) }.orEmpty(),
                teacher = teacherMatch?.let { firstNonBlank(it) }.orEmpty()
            )
            val existing = merged[courseId]
            if (existing == null) {
                merged[courseId] = found
            } else {
                // 同名课程在页面上出现多次，先取到的可能只有 id，后一条才带名字
                merged[courseId] = existing.copy(
                    clazzId = existing.clazzId.ifBlank { found.clazzId },
                    cpi = existing.cpi.ifBlank { found.cpi },
                    name = existing.name.ifBlank { found.name },
                    teacher = existing.teacher.ifBlank { found.teacher }
                )
            }
        }
        return merged.values.toList().filter { it.courseId.isNotBlank() }.let { list ->
            // 教师名在卡片里、不在 `<a>` 块内，块内取不到。这里退一步按顺序贴，
            // 且**只在数量完全对得上时**才贴：教师名填错只是显示问题，
            // 而课程名/id 的错位会让用户点开完全另一门课，两者风险不对等，所以分开处理。
            val teachers = COURSE_TEACHER.findAll(html)
                .map { firstNonBlank(it) }
                .filter { it.isNotBlank() }
                .toList()
            if (teachers.size != list.size) {
                list
            } else {
                list.mapIndexed { index, course ->
                    if (course.teacher.isNotBlank()) course else course.copy(teacher = teachers[index])
                }
            }
        }
    }

    /** 把 HTML 按 `<a ...>...</a>` 切成块，只留含「进入课程」链接的那些。 */
    private fun anchorBlocks(html: String): List<String> {
        if (html.isBlank()) return emptyList()
        val blocks = ArrayList<String>()
        for (m in ANCHOR_BLOCK.findAll(html)) {
            val block = m.value
            if (block.contains("stucoursemiddle?")) blocks.add(block)
        }
        return blocks
    }

    /** 两个分组只有一个是命中的（`title` 属性优先，标签内文字兜底），取第一个非空。 */
    private fun firstNonBlank(match: MatchResult): String {
        for (i in 1 until match.groupValues.size) {
            val text = Html.decode(match.groupValues[i]).trim()
            if (text.isNotBlank()) return text
        }
        return ""
    }

    /** 从 `a=1&b=2` 这种查询串里取一个参数值（已经过实体反转义）。 */
    private fun param(query: String, key: String): String? {
        val text = Html.decode(query)
        for (part in text.split('&')) {
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            if (part.substring(0, eq).trim().equals(key, ignoreCase = true)) {
                return part.substring(eq + 1).trim().trimEnd('"', '\'', '>', ' ').takeIf { it.isNotBlank() }
            }
        }
        return null
    }

    // ------------------------------------------------------------------ 作业列表

    /**
     * 解析作业列表（iframe 里的 `mooc2/work/list`）。
     *
     * id 必须用 URL 里的 `workId`：同名作业确实存在两条（一条未交、一条待批阅），
     * 用标题当键会把它们合并成一条，直接丢掉「未交」那条要提醒的。
     */
    fun parseWorkList(html: String, courseId: String, courseName: String): List<WorkItem> {
        if (html.isBlank()) return emptyList()
        val out = ArrayList<WorkItem>()
        for (li in Html.elements(html, "li")) {
            val attrs = li.attrs()
            val data = attrs["data"].orEmpty()
            // 只认真正能点开的作业项；列表页的其它 li（筛选按钮）没有 data 链接
            if (!data.contains("/work/task") && !attrs["onclick"].orEmpty().contains("goTask")) continue
            val url = Html.decode(data).trim()
            val title = li.firstTextOf("p", "overHidden2")?.trim().orEmpty()
            val status = li.firstTextOf("p", "status")?.trim().orEmpty()
            val workId = WORK_ID.find(url)?.groupValues?.getOrNull(1)
            val id = workId?.takeIf { it.isNotBlank() }
                ?: (listOf(courseId, title, status).joinToString("#") + "#" + out.size)
            out.add(
                WorkItem(
                    id = id,
                    courseId = courseId,
                    courseName = courseName,
                    title = title.ifBlank {
                        attrs["aria-label"].orEmpty().substringBefore(';').trim()
                    },
                    status = status.ifBlank {
                        attrs["aria-label"].orEmpty().substringAfter(';', "").trim()
                    },
                    taskUrl = url
                )
            )
        }
        return out
    }

    // ------------------------------------------------------------------ 作业详情（截止时间）

    /**
     * 从作业详情页抠截止时间。列表页完全没有截止时间，只有详情页正文这一句：
     * `作答时间: 11-03 16:11 至 11-04 23:00`（空格可有可无，日期不带年份）。
     *
     * @param termStart 学期起始日，用来补年份；null 时退回 [fallbackYear]
     * @param fallbackYear 拿不到 [termStart] 时用的年份
     */
    fun parseWorkDeadline(html: String, termStart: LocalDate?, fallbackYear: Int): LocalDateTime? {
        if (html.isBlank()) return null
        val text = Html.text(html)
        val match = ANSWER_RANGE.find(text) ?: return null
        val end = parseMonthDayTime(match.groupValues[2]) ?: return null
        val baseYear = termStart?.year ?: fallbackYear
        // 学期起始月份是分界：9 月开学的学期里 1 月属于次年，2 月开学的学期里 1 月也属于次年
        val year = yearOf(end.monthValue, baseYear, termStart?.monthValue ?: 9)
        return LocalDateTime.of(year, end.monthValue, end.dayOfMonth, end.hour, end.minute)
    }

    /**
     * 把「没有年份的月-日」补成能自洽的年份。
     *
     * 学期一般 9 月开（春季 2 月开），期末作业却可能落在次年 1 月；不补就会得到
     * 「学期 2026-09 开始，作业 2026-01 截止」这种时间上不可能的截止日。
     * 同一学期内「12-28 至 01-04」这种跨年区间也由这里自动对齐，不需要额外 +1。
     */
    private fun yearOf(month: Int, baseYear: Int, termMonth: Int): Int =
        if (month >= termMonth) baseYear else baseYear + 1

    private fun parseMonthDayTime(raw: String): MonthDayTime? {
        val m = MONTH_DAY_TIME.find(raw.trim()) ?: return null
        val month = m.groupValues[1].toIntOrNull() ?: return null
        val day = m.groupValues[2].toIntOrNull() ?: return null
        val hour = m.groupValues[3].toIntOrNull() ?: return null
        val minute = m.groupValues[4].toIntOrNull() ?: return null
        if (month !in 1..12 || day !in 1..31 || hour !in 0..23 || minute !in 0..59) return null
        return MonthDayTime(month, day, hour, minute)
    }

    private class MonthDayTime(val monthValue: Int, val dayOfMonth: Int, val hour: Int, val minute: Int)

    // ------------------------------------------------------------------ 考试列表

    /**
     * 解析考试列表（iframe 里的 `exam-ans/mooc2/exam/exam-list`）。
     *
     * 接口不给绝对截止时间，只给「剩余114小时25分钟」这种相对文案，
     * 所以必须用「抓取时刻 + 剩余时长」反推；抓取时刻由调用方传入，避免本函数变成非纯函数。
     */
    fun parseExamList(
        html: String,
        courseId: String,
        courseName: String,
        now: LocalDateTime
    ): List<ExamItem> {
        if (html.isBlank()) return emptyList()
        val out = ArrayList<ExamItem>()
        val usedIds = HashSet<String>()
        for (li in Html.elements(html, "li")) {
            val inner = li.inner
            val idMatch = EXAM_HANDLER.find(inner) ?: continue
            val examId = idMatch.groupValues[1].trim().ifBlank { idMatch.groupValues[2].trim() }
            val relationId = idMatch.groupValues[2].trim()
            if (examId.isBlank()) continue
            val title = li.firstTextOf("p", "overHidden2")?.trim().orEmpty()
            if (title.isBlank()) continue
            val status = li.firstTextOf("p", "status")?.trim().orEmpty()
            val tip = li.firstAttrOf("div", "span_tip", "title")?.let { Html.decode(it).trim() }
                ?: li.firstTextOf("div", "span_tip")?.trim().orEmpty()

            val timeDiv = Html.elements(inner, "div").firstOrNull { "time" in it.classTokens() }
            val remainText = timeDiv?.let { Html.text(it.outer) }?.trim().orEmpty()
            // class 含 notOver 才是未截止；over 表示已经结束，剩余文案不可信
            val timeTokens = timeDiv?.classTokens().orEmpty()
            val open = "notOver" in timeTokens && "over" !in timeTokens
            val remainMinutes = if (open) remainText.let { remainMinutesOf(it) } else null

            var id = examId
            if (!usedIds.add(id)) id = "$examId-$relationId"
            usedIds.add(id)

            out.add(
                ExamItem(
                    id = id,
                    courseId = courseId,
                    courseName = courseName,
                    title = title,
                    status = status,
                    remainText = remainText,
                    dueAt = remainMinutes?.let { now.plusMinutes(it) },
                    tip = tip
                )
            )
        }
        return out
    }

    /**
     * 解析「任务」页（iframe 里的 `mobilelearn.chaoxing.com/page/active/stuActiveList`）。
     *
     * 为什么要单独解析：实测 Python程序设计 的「作业」页是空的（`作业列表 … 0/0 暂无作业`），
     * 它真正的作业挂在「任务」页上。只解析作业页会把这类课显示成「没有作业」，让人以为抓漏了。
     *
     * 只取「进行中」那批：它们带 `taskuserid` 属性、没有链接也没有截止时间；
     * 「已结束」那批是签到、选人一类过期活动，虽有「结束时间」但没有催的意义，跳过。
     */
    fun parseTaskList(html: String, courseId: String, courseName: String): List<WorkItem> {
        if (html.isBlank()) return emptyList()
        val out = ArrayList<WorkItem>()
        for (li in Html.elements(html, "li")) {
            val attrs = li.attrs()
            val taskUserId = attrs["taskuserid"].orEmpty().trim()
            // 没有 taskuserid 的一律不认：「已结束」项只有 activeid，签到类活动抓来只会变噪音
            if (taskUserId.isBlank()) continue
            val title = li.firstTextOf("p", "overHidden2")?.trim().orEmpty()
            if (title.isBlank()) continue
            out.add(
                WorkItem(
                    id = "task:$taskUserId",
                    courseId = courseId,
                    courseName = courseName,
                    title = title,
                    status = "进行中"
                )
            )
        }
        return out
    }

    /** 「剩余3天2小时」「剩余114小时25分钟」「剩余45分钟」都要认。 */
    private fun remainMinutesOf(text: String): Long? {
        if (text.isBlank()) return null
        DAY_HOUR_MIN.find(text)?.let { m ->
            return days(m.groupValues[1]) + hours(m.groupValues[2]) + hours(m.groupValues[3]) / 60
        }
        DAY_HOUR.find(text)?.let { m ->
            return days(m.groupValues[1]) + hours(m.groupValues[2])
        }
        HOUR_MIN.find(text)?.let { m ->
            return hours(m.groupValues[1]) + minutes(m.groupValues[2])
        }
        MIN_ONLY.find(text)?.let { m -> return minutes(m.groupValues[1]) }
        HOUR_ONLY.find(text)?.let { m -> return hours(m.groupValues[1]) }
        return null
    }

    private fun days(raw: String): Long = (raw.toLongOrNull() ?: 0L) * 24L * 60L
    private fun hours(raw: String): Long = (raw.toLongOrNull() ?: 0L) * 60L
    private fun minutes(raw: String): Long = raw.toLongOrNull() ?: 0L

    // ------------------------------------------------------------------ 正则

    private val PROGRESS = Regex("""任务点进度\s*[:：]\s*(\d+)\s*/\s*(\d+)""")

    /** 兜底解析用：课程卡片上「进入课程」的链接，`courseid` 一定在里面。 */
    private val COURSE_LINK = Regex("""stucoursemiddle\?([^"'\s>]+)""")

    /** 兜底解析用：课程名（`span.course-name` 的 `title` 属性或标签内文字）。 */
    private val COURSE_NAME = Regex(
        """class="[^"]*course-name[^"]*"[^>]*title="([^"]+)""" +
            """|class="[^"]*course-name[^"]*"[^>]*>([^<]+)<"""
    )

    /** 兜底解析用：任课教师（`p.color3` 的 `title` 或标签内文字）。 */
    private val COURSE_TEACHER = Regex(
        """class="[^"]*color3[^"]*"[^>]*title="([^"]+)"|class="[^"]*color3[^"]*"[^>]*>([^<]+)<"""
    )

    /** 兜底解析用：把 HTML 切成一个个 `<a ...>...</a>` 块，块内配对 id 与课程名。 */
    private val ANCHOR_BLOCK = Regex("""<a\b[^>]*>.*?</a>""", setOf(RegexOption.DOT_MATCHES_ALL))
    private val WORK_ID = Regex("""[?&]workId=(\d+)""")
    private val ANSWER_RANGE = Regex(
        """作答时间\s*[:：]\s*(\d{1,2}-\d{1,2}\s*\d{1,2}:\d{2})\s*至\s*(\d{1,2}-\d{1,2}\s*\d{1,2}:\d{2})"""
    )
    private val MONTH_DAY_TIME = Regex("""(\d{1,2})-(\d{1,2})\s*(\d{1,2}):(\d{2})""")
    private val EXAM_HANDLER = Regex("""viewExamAnswer\('([^']*)'\s*,\s*'([^']*)'\)""")
    private val DAY_HOUR_MIN = Regex("""剩余\s*(\d+)\s*天\s*(\d+)\s*小时\s*(\d+)\s*分钟""")
    private val DAY_HOUR = Regex("""剩余\s*(\d+)\s*天\s*(\d+)\s*小时""")
    private val HOUR_MIN = Regex("""剩余\s*(\d+)\s*小时\s*(\d+)\s*分钟""")
    private val MIN_ONLY = Regex("""剩余\s*(\d+)\s*分钟""")
    private val HOUR_ONLY = Regex("""剩余\s*(\d+)\s*小时""")

    // ------------------------------------------------------------------ 极简 HTML 扫描

    /**
     * 够用的 HTML 扫描器：只做三件事——按标签名取**配对完整**的元素块、读属性、取纯文本。
     *
     * 之所以自己写：`Regex("<div.*?</div>")` 这类写法遇到嵌套必错，
     * 而课程卡片的 btm-cover 正是嵌套两层的情况（踩过，会配错课）。
     */
    private object Html {

        class Element(val start: Int, val openEnd: Int, val innerEnd: Int, val end: Int, private val src: String) {
            val inner: String get() = src.substring(openEnd, innerEnd)
            val outer: String get() = src.substring(start, end)

            fun attrs(): Map<String, String> = parseAttrs(src, start + 1, openEnd - 1)

            fun classTokens(): List<String> =
                attrs()["class"].orEmpty().split(CLASS_SPLIT).filter { it.isNotBlank() }

            /** 取子元素里第一个 class 含 [token] 的 [tag] 的某个属性。 */
            fun firstAttrOf(tag: String, token: String, attr: String): String? =
                elements(inner, tag).firstOrNull { token in it.classTokens() }?.attrs()?.get(attr)

            /** 取子元素里第一个 class 含 [token] 的 [tag] 的纯文本。 */
            fun firstTextOf(tag: String, token: String): String? =
                elements(inner, tag).firstOrNull { token in it.classTokens() }
                    ?.let { text(it.outer) }?.trim()?.takeIf { it.isNotBlank() }

            /** 取子元素里第一个 [tag] 的纯文本，不看 class（移动版列表的 `<dd>` 就没有 class）。 */
            fun firstTagText(tag: String): String? =
                elements(inner, tag).firstOrNull()?.let { text(it.outer) }?.trim()?.takeIf { it.isNotBlank() }

            /** 整块纯文本（含子元素文字），已解实体并压过空白。 */
            val plain: String get() = text(outer)
        }

        /**
         * 全部**配对完整**的 [tag] 元素，**包含嵌套的**（课程卡片就嵌在列表容器里）。
         * 返回按出现位置升序，父元素排在子元素之前。
         */
        fun elements(html: String, tag: String): List<Element> {
            val open = ArrayList<OpenTag>()
            val out = ArrayList<Element>()
            var i = 0
            while (true) {
                val t = nextTag(html, i) ?: break
                i = t.openEnd
                if (t.name == "script" || t.name == "style") {
                    if (!t.closing) i = skipRawText(html, t.openEnd, t.name)
                    continue
                }
                if (t.name != tag) continue
                if (t.selfClosing) {
                    out.add(Element(t.start, t.openEnd, t.start, t.openEnd, html))
                    continue
                }
                if (!t.closing) {
                    open.add(OpenTag(t.start, t.openEnd))
                    continue
                }
                // 只压入了同名开标签，所以闭合时配对栈顶即可；没有栈顶说明这段是残缺 HTML，跳过
                val last = open.removeLastOrNull() ?: continue
                out.add(Element(last.start, last.openEnd, t.start, t.openEnd, html))
            }
            out.sortBy { it.start }
            return out
        }

        private class OpenTag(val start: Int, val openEnd: Int)

        private class Tag(
            val start: Int,
            val openEnd: Int,
            val name: String,
            val closing: Boolean,
            val selfClosing: Boolean
        )

        private fun nextTag(html: String, from: Int): Tag? {
            var i = from
            while (i < html.length) {
                val lt = html.indexOf('<', i)
                if (lt < 0) return null
                if (html.startsWith("<!--", lt)) {
                    val e = html.indexOf("-->", lt + 4)
                    if (e < 0) return null
                    i = e + 3
                    continue
                }
                if (html.startsWith("<!", lt) || html.startsWith("<?", lt)) {
                    i = lt + 2
                    continue
                }
                val closing = html[lt + 1] == '/'
                val nameStart = lt + if (closing) 2 else 1
                var p = nameStart
                while (p < html.length && isNameChar(html[p])) p++
                if (p == nameStart) {
                    i = lt + 1
                    continue
                }
                val gt = tagEnd(html, p)
                if (gt < 0) return null
                val name = html.substring(nameStart, p).lowercase()
                // 空元素（input/img/br…）在 HTML 里可能不加 `/` 也不闭合，必须按自闭合处理，
                // 否则它们会一直压在开标签栈里，真实页面上的 `input[type=hidden]` 就全取不到。
                val selfClosing = VOID_TAGS.contains(name) || (gt > 0 && html[gt - 1] == '/')
                return Tag(lt, gt + 1, name, closing, selfClosing)
            }
            return null
        }

        /** HTML 规范里的 void 元素（没有结束标签）。 */
        private val VOID_TAGS = setOf(
            "area", "base", "br", "col", "embed", "hr", "img", "input",
            "link", "meta", "param", "source", "track", "wbr"
        )

        private fun isNameChar(c: Char): Boolean =
            c.isLetterOrDigit() || c == '-' || c == '_' || c == ':'

        /** 找开标签的 `>`，跳过引号里的内容（属性值里出现 `>` 不会截断）。 */
        private fun tagEnd(html: String, from: Int): Int {
            var quote = ' '
            var i = from
            while (i < html.length) {
                val c = html[i]
                if (quote != ' ') {
                    if (c == quote) quote = ' '
                } else if (c == '"' || c == '\'') {
                    quote = c
                } else if (c == '>') {
                    return i
                }
                i++
            }
            return -1
        }

        private fun skipRawText(html: String, from: Int, tag: String): Int {
            val close = html.indexOf("</$tag", from, ignoreCase = true)
            if (close < 0) return html.length
            val gt = html.indexOf('>', close)
            return if (gt < 0) html.length else gt + 1
        }

        fun parseAttrs(html: String, from: Int, to: Int): Map<String, String> {
            val map = HashMap<String, String>()
            var i = from.coerceIn(0, html.length)
            val limit = to.coerceIn(i, html.length)
            while (i < limit) {
                while (i < limit && (html[i].isWhitespace() || html[i] == '/')) i++
                val nameStart = i
                while (i < limit && html[i] != '=' && !html[i].isWhitespace() && html[i] != '/') i++
                if (i <= nameStart) {
                    i++
                    continue
                }
                val name = html.substring(nameStart, i).lowercase()
                while (i < limit && html[i].isWhitespace()) i++
                if (i < limit && html[i] == '=') {
                    i++
                    while (i < limit && html[i].isWhitespace()) i++
                    val quoted = i < limit && (html[i] == '"' || html[i] == '\'')
                    val quote = if (quoted) html[i] else ' '
                    if (quoted) i++
                    val valueStart = i
                    if (quoted) {
                        while (i < limit && html[i] != quote) i++
                    } else {
                        while (i < limit && !html[i].isWhitespace()) i++
                    }
                    map[name] = html.substring(valueStart, i)
                    if (quoted && i < limit) i++
                } else {
                    map[name] = ""
                }
            }
            return map
        }

        /** 去掉标签、解实体、把连续空白压成单个空格（保留分隔，便于正则匹配）。 */
        fun text(html: String): String {
            val sb = StringBuilder(html.length)
            var i = 0
            while (i < html.length) {
                val lt = html.indexOf('<', i)
                if (lt < 0) {
                    sb.append(html, i, html.length)
                    break
                }
                sb.append(html, i, lt)
                if (html.startsWith("<!--", lt)) {
                    val e = html.indexOf("-->", lt + 4)
                    i = if (e < 0) html.length else e + 3
                    continue
                }
                val gt = html.indexOf('>', lt)
                if (gt < 0) break
                i = gt + 1
            }
            return decode(sb.toString()).replace(WHITESPACE, " ").trim()
        }

        fun decode(raw: String): String {
            if ('&' !in raw) return raw
            val sb = StringBuilder(raw.length)
            var i = 0
            while (i < raw.length) {
                val c = raw[i]
                if (c != '&') {
                    sb.append(c)
                    i++
                    continue
                }
                val semi = raw.indexOf(';', i)
                if (semi < 0 || semi - i > 10) {
                    sb.append(c)
                    i++
                    continue
                }
                val body = raw.substring(i + 1, semi)
                val decoded = when {
                    body == "amp" -> "&"
                    body == "lt" -> "<"
                    body == "gt" -> ">"
                    body == "quot" -> "\""
                    body == "apos" -> "'"
                    body == "nbsp" -> " "
                    body.startsWith("#x") || body.startsWith("#X") ->
                        body.substring(2).toIntOrNull(16)?.let { codePoint(it) }
                    body.startsWith("#") -> body.substring(1).toIntOrNull()?.let { codePoint(it) }
                    else -> null
                }
                if (decoded == null) {
                    sb.append(c)
                    i++
                } else {
                    sb.append(decoded)
                    i = semi + 1
                }
            }
            return sb.toString()
        }

        private fun codePoint(code: Int): String? {
            if (code <= 0 || code > 0x10FFFF) return null
            return String(Character.toChars(code))
        }

        private val WHITESPACE = Regex("""[\s\u00a0]+""")
        private val CLASS_SPLIT = Regex("""\s+""")
    }
}
