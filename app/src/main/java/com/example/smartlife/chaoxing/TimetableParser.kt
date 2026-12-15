package com.example.smartlife.chaoxing

import android.util.Log
import com.example.smartlife.model.Course
import com.example.smartlife.model.CourseSession
import com.example.smartlife.model.SectionGroup
import com.example.smartlife.model.SectionTime
import com.example.smartlife.model.SectionTimes
import com.example.smartlife.model.TimetableSnapshot
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 学习通课表响应的宽容解析器。
 *
 * 设计前提：真实响应字段名无法离线确认（本机没有可用的登录账号），
 * 所以这里不绑定某一种固定结构，而是
 * 1) 递归找出「看起来像课表条目」的数组（元素同时带课程名类字段和星期/节次类字段）；
 * 2) 对每个字段尝试一组常见命名；
 * 3) 单条记录解析不出来就记一条 note 跳过，绝不整批判失败。
 *
 * 拿不到的信息一律留空（weeks 空 = 每周都上，termStart null = 让用户自己选），
 * 不猜、不填假数据。
 */
internal object TimetableParser {

    private const val TAG = "ChaoxingSync"

    /** 周次上限；超出的数字当作脏数据丢掉，避免生成上万周的课。 */
    const val MAX_WEEK = 60

    /** 作息分组 id 前缀，和 model 层 SectionGroup 的约定一致。 */
    private const val CAMPUS_GROUP_PREFIX = "campus:"
    private const val WEEKS_GROUP_PREFIX = "weeks:"

    private val REGEX_INT = Regex("""\d+""")

    internal class Parsed(
        val snapshot: TimetableSnapshot,
        val warnings: List<String>,
        /** 确实定位到了候选课表容器（即使一条也没解析出来）。用来区分「接口空」和「结构全变」 */
        val containerFound: Boolean,
        /** 学习通 curriculum.maxWeek；同步时按周抓取要用它决定抓几周 */
        val maxWeek: Int? = null,
        /** 接口明确应答了「成功但零门课」，区别于「结构对不上」 */
        val acknowledgedEmpty: Boolean = false,
        /**
         * 有课程记录的周次不是响应里读出来的（字段缺失或写法不认识）。
         *
         * 注意：这个标记**不再**用来决定要不要逐周抓取。真实响应里每行都带 `weeks`，
         * 只是值全是当前周（例如清一色 `"8"`），此时 inferredWeeks 为 false，
         * 但整学期显然没拿全。逐周抓取的判据已经改成单纯的 `maxWeek > 1`（见 TimetableSync）。
         * 保留它只用于诊断日志和「周次信息是否可信」的提示。
         */
        val inferredWeeks: Boolean = false,
        /** curriculum.currentWeek，导出原始数据时用来决定导哪一周 */
        val currentWeek: Int? = null
    ) {
        val hasSessions: Boolean get() = snapshot.sessions.isNotEmpty()
    }

    /** 解析过程中的旁证，用可变容器往外传，避免每层都改返回类型。 */
    private class Inferred(var value: Boolean = false)

    /** 一条解析成功的原生课程 + 它的周次是不是推断出来的 */
    private class Row(val session: CourseSession, val weeksInferred: Boolean)

    // ------------------------------------------------------------------ 字段名候选

    private val NAME_KEYS = listOf(
        "name", "courseName", "course_name", "coursename", "title", "courseTitle",
        "lessonName", "lesson_name", "kbName", "subject"
    )
    private val TEACHER_KEYS = listOf(
        "teacher", "teacherName", "teachername", "teacher_name", "personName",
        "tutor", "jsName", "js"
    )
    private val LOCATION_KEYS = listOf(
        "location", "place", "classroom", "classRoom", "room", "address",
        "site", "classPlace", "placeName", "cdmc"
    )
    private val ID_KEYS = listOf(
        "courseId", "courseid", "course_id", "clazzId", "clazzid", "classId",
        "classid", "id", "lessonId", "lessonid", "kbId"
    )
    private val DAY_KEYS = listOf(
        "dayOfWeek", "dayofweek", "day_of_week", "weekDay", "weekday", "week_day",
        "day", "xingqi", "week"
    )
    private val START_SECTION_KEYS = listOf(
        "startSection", "startsection", "start_section", "sectionStart", "startNode",
        "beginSection", "startJie", "qsj", "section"
    )
    private val END_SECTION_KEYS = listOf(
        "endSection", "endsection", "end_section", "sectionEnd", "endNode",
        "finishSection", "endJie", "jsj"
    )
    private val SECTION_RANGE_KEYS = listOf(
        "section", "sections", "sectionRange", "node", "nodes", "jie", "jieci",
        "sectionText", "sectionStr", "nodeText", "jc"
    )
    private val WEEKS_KEYS = listOf(
        "weeks", "weekList", "weeklist", "weekRange", "weekStr", "weekstr", "weeksStr",
        "weekNums", "weeknum", "week", "weekText", "zc", "zcd"
    )

    private val TERM_START_KEYS = setOf(
        "termstart", "termbegindate", "firstweekdate", "xueqistart",
        "termstarttime", "semesterstart", "coursesbegindate", "termstartdate"
    )
    private val TOTAL_WEEK_KEYS = setOf("totalweeks", "totalweek", "weekcount", "maxweek", "termweeks")
    private val SECTION_TABLE_KEYS = setOf(
        "sections", "sectiontimes", "sectionlist", "nodetimelist", "sectionarray", "jieshijian"
    )

    // ------------------------------------------------------------------ 入口

    /**
     * @param fallbackWeek 本次请求显式带了 `week=N` 时传 N。学习通按周返回的响应里
     *   某行可能不再带 `weeks` 字段，此时「这是第 N 周」不是猜的，而是请求参数本身。
     * @return null 表示响应里完全没有可解析的 JSON（网络断了、返回纯文本错误页等）。
     */
    fun parsePayload(raw: String, source: String, fallbackWeek: Int? = null): Parsed? {
        val roots = collectRoots(raw)
        if (roots.isEmpty()) {
            Log.w(TAG, "响应里没有可解析的 JSON，前 300 字：" + raw.take(300))
            return null
        }

        // 学习通原生结构（data.curriculum + data.lessonArray）优先走专用分支：
        // 那里有 earlyMorningSection 节次偏移、maxWeek、firstWeekDate 等通用规则猜不出来的语义
        findNativePayload(roots)?.let { native ->
            val notes = LinkedHashSet<String>()
            return parseNative(native, envelopeResult(roots), source, notes, fallbackWeek)
        }

        val arrays = ArrayList<Pair<String, JSONArray>>()
        for (root in roots) collectArrays(root, arrays, "")

        var best: List<CourseSession> = emptyList()
        var bestNotes: Set<String> = emptySet()
        var bestInferred = false
        var containerFound = false

        for ((hint, array) in arrays) {
            if (array.length() == 0) continue
            val notes = LinkedHashSet<String>()
            val inferred = Inferred()
            val sessions = parseLessonArray(array, hint, notes, inferred)
            if (sessions.size > best.size) {
                best = sessions
                bestNotes = notes
                bestInferred = inferred.value
                containerFound = true
            } else if (sessions.isEmpty() && notes.isNotEmpty()) {
                // 有数组但一条都解析不出来，也算「摸到容器了」，但结构对不上
                containerFound = true
            }
        }

        if (best.isEmpty()) {
            return Parsed(
                snapshot = TimetableSnapshot(source = source),
                warnings = bestNotes.toList(),
                containerFound = containerFound
            )
        }

        val meta = Meta()
        for (root in roots) scanMeta(root, meta)

        val snapshot = TimetableSnapshot(
            courses = buildCourses(best),
            sessions = best,
            sections = meta.sections,
            termStart = meta.termStart,
            totalWeeks = meta.totalWeeks,
            source = source
        )
        return Parsed(
            snapshot = snapshot,
            warnings = bestNotes.toList(),
            containerFound = true,
            maxWeek = meta.totalWeeks,
            inferredWeeks = bestInferred
        )
    }

    // ------------------------------------------------------------------ 学习通原生结构

    /**
     * 顶层信封 `{result, msg?, errorMsg?, data}` 里的成功判定。
     * 必须容忍 `result` 是字符串（网关异常时给的是 `"0"`），所以不能写 `result == 0`。
     *
     * @return true=成功，false=业务失败，null=响应里根本没有 result 字段（不是学习通信封）
     */
    fun envelopeOk(raw: String): Boolean? {
        val root = collectRoots(raw).firstOrNull() as? JSONObject ?: return null
        if (!root.has("result")) return null
        return isSuccessFlag(root.opt("result"))
    }

    /** 业务失败时的提示语；`msg` 与 `errorMsg` 是两个不同的 key，按优先级取第一个非空的。 */
    fun envelopeMessage(raw: String): String? {
        val root = collectRoots(raw).firstOrNull() as? JSONObject ?: return null
        for (key in arrayOf("msg", "errorMsg", "message", "errMsg")) {
            val value = root.opt(key)
            if (value is String && value.isNotBlank()) return value.trim()
        }
        return null
    }

    private fun envelopeResult(roots: List<Any>): Any? {
        for (root in roots) {
            if (root is JSONObject && root.has("result")) return root.opt("result")
        }
        return null
    }

    private fun isSuccessFlag(value: Any?): Boolean = when (value) {
        is Number -> value.toInt() == 1
        is String -> value.trim() == "1" || value.trim().equals("true", ignoreCase = true)
        is Boolean -> value
        else -> false
    }

    /**
     * 找出 `data` 那一层：同时带 `curriculum` 或 `lessonArray` 的对象。
     * 也接受第三方客户端把逐周结果拼成的 `{curriculum, weeks:[{week, rows:[...]}]}`。
     */
    private fun findNativePayload(roots: List<Any>): JSONObject? {
        var found: JSONObject? = null
        fun walk(node: Any?, depth: Int) {
            if (found != null || depth > 6) return
            when (node) {
                is JSONObject -> {
                    if (node.has("curriculum") || node.has("lessonArray")) {
                        found = node
                        return
                    }
                    val keys = node.keys()
                    while (keys.hasNext()) {
                        val value = node.opt(keys.next())
                        if (value is JSONObject || value is JSONArray) walk(value, depth + 1)
                    }
                }
                is JSONArray -> for (i in 0 until minOf(node.length(), 20)) {
                    walk(node.opt(i), depth + 1)
                }
            }
        }
        roots.forEach { walk(it, 0) }
        return found
    }

    private fun parseNative(
        data: JSONObject,
        result: Any?,
        source: String,
        notes: MutableSet<String>,
        fallbackWeek: Int?
    ): Parsed {
        val curriculum = data.optJSONObject("curriculum")
        val maxWeek = curriculum?.let { readMaxWeek(it) }
        val termStart = curriculum?.let { readTermStart(it) }

        // 一份响应里可能有多套作息（多校区、按周次变体）。第一套当默认，其余进 sectionGroups。
        val tables = curriculum?.let { readSectionTables(it) } ?: emptyList()
        val defaultTable = tables.firstOrNull()
        val sections = defaultTable?.sections
        val defaultOffset = defaultTable?.let { offsetOf(it) } ?: 0

        val campusTables = tables.filter { it.groupId != null && it.groupId.startsWith(CAMPUS_GROUP_PREFIX) }
        val sectionGroups = buildSectionGroups(tables)

        val byKey = LinkedHashMap<String, CourseSession>()
        var skipped = 0
        // 只要有一条课要靠 fallbackWeek 补周次，就说明这份响应不含完整周次信息，需要逐周抓
        var weeksInferred = false

        // 行内可能带校区线索；只有唯一命中某个校区的名字才认，否则保持 null（= 跟随默认作息）
        fun groupIdFor(lesson: JSONObject): Pair<Int, String?> {
            val table = matchCampusTable(lesson, campusTables) ?: return defaultOffset to null
            if (table === defaultTable) return defaultOffset to null
            return offsetOf(table) to table.groupId
        }

        fun take(lesson: JSONObject) {
            val (offset, groupId) = groupIdFor(lesson)
            val row = nativeLesson(lesson, offset, groupId, notes, fallbackWeek)
            if (row == null) {
                skipped++
            } else {
                byKey[row.session.key] = row.session
                if (row.weeksInferred) weeksInferred = true
            }
        }

        val lessonArray = data.optJSONArray("lessonArray")
        if (lessonArray != null) {
            for (i in 0 until lessonArray.length()) {
                lessonArray.optJSONObject(i)?.let { take(it) } ?: run { skipped++ }
            }
        }

        // 逐周拼接形态：weeks[].rows[]，或任何嵌套的课表数组
        if (lessonArray == null || byKey.isEmpty()) {
            val arrays = ArrayList<Pair<String, JSONArray>>()
            collectArrays(data, arrays, "")
            for ((hint, array) in arrays) {
                if (hint == "lessonArray") continue
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val row = nativeLesson(item, defaultOffset, null, notes, fallbackWeek) ?: continue
                    byKey[row.session.key] = row.session
                    if (row.weeksInferred) weeksInferred = true
                }
            }
        }

        if (skipped > 0) {
            notes.add("$skipped 条课程记录字段不全，已跳过（见 Logcat ChaoxingSync）")
        }

        val sessions = byKey.values.toList()
        val snapshot = TimetableSnapshot(
            courses = buildCourses(sessions),
            sessions = sessions,
            sections = sections,
            sectionGroups = sectionGroups.takeIf { it.isNotEmpty() },
            termStart = termStart,
            totalWeeks = maxWeek,
            source = source
        )
        return Parsed(
            snapshot = snapshot,
            warnings = notes.toList(),
            containerFound = true,
            maxWeek = maxWeek,
            acknowledgedEmpty = sessions.isEmpty() && isSuccessFlag(result),
            inferredWeeks = weeksInferred,
            currentWeek = curriculum?.let { readCurrentWeek(it) }
        )
    }

    /**
     * 除默认表以外的作息分组，内容完全相同的去重。
     *
     * `weeksLessonTimeConfigArray` 也走这里：它只在真的和默认作息不一样时才会留下来
     * （一样的话签名相同，被 [seen] 丢掉），避免正常学校凭空多出一堆分组。
     */
    private fun buildSectionGroups(tables: List<SectionTable>): List<SectionGroup> {
        if (tables.size <= 1) return emptyList()
        val seen = HashSet<String>()
        tables.first().let { seen.add(signature(it.sections)) }
        val out = ArrayList<SectionGroup>()
        for (table in tables.drop(1)) {
            val id = table.groupId ?: continue
            if (!seen.add(signature(table.sections))) continue
            out.add(SectionGroup(id = id, name = table.name, sections = table.sections))
        }
        return out
    }

    private fun signature(sections: List<SectionTime>): String =
        sections.joinToString("|") { "${it.start}-${it.end}" }

    /**
     * 节次偏移现在是**恒为 0**。
     *
     * 早自习占用的那些行已经在 [stripEarlySlots] 里从作息表头上裁掉了，
     * 裁完之后「作息表第 N 项」就是「第 N 节」，`beginNumber` 直接用即可。
     * 保留这个函数是为了让调用点读起来仍然是「取偏移」的语义，将来若遇到
     * 不能裁表（中途有空行）的情况还能重新引入。
     */
    private fun offsetOf(table: SectionTable): Int = 0

    // ------------------------------------------------------------------ 校区归属

    private val CAMPUS_KEYS = listOf(
        "campusName", "campus", "campusId", "campusNo", "campusCode",
        "areaName", "schoolArea"
    )

    /**
     * 课程行归属哪个校区作息。
     *
     * 只在**唯一命中**时返回对应表：行内的校区字段或教室名里出现某个校区名，且只有一个校区对得上。
     * 对不上、或同时命中多个（「本部」和「本部东区」这种）一律返回 null，让课程跟随默认作息，
     * 由用户在界面上手动指定。宁可不填，也不要把课挂到错的作息上——那会让提醒时间整体错掉。
     */
    private fun matchCampusTable(lesson: JSONObject, campusTables: List<SectionTable>): SectionTable? {
        if (campusTables.isEmpty()) return null
        val hints = ArrayList<String>()
        // 校区名主要在 extend 里的 campus 字段，也兼容行内直接给的情况
        readCampus(lesson)?.let { hints.add(it) }
        firstString(lesson, CAMPUS_KEYS).trim().takeIf { it.isNotEmpty() }?.let { hints.add(it) }
        // 校区名经常直接写在教室名前缀里（「南校区A101」）
        firstString(lesson, listOf("location", "classRoom", "classroom", "place")).trim()
            .takeIf { it.isNotEmpty() }?.let { hints.add(it) }
        if (hints.isEmpty()) return null

        var hit: SectionTable? = null
        for (table in campusTables) {
            val name = table.name.trim()
            if (name.length < 2) continue
            val matched = hints.any { hint ->
                hint == name || hint.contains(name) || (hint.length >= 2 && name.contains(hint))
            }
            if (!matched) continue
            if (hit != null && hit !== table) return null   // 多个校区都对得上，不猜
            hit = table
        }
        return hit
    }

    /** 原生 lesson 行。字段名是前端渲染代码实际读的那几个，不猜其它命名。 */
    private fun nativeLesson(
        lesson: JSONObject,
        offset: Int,
        sectionGroupId: String?,
        notes: MutableSet<String>,
        fallbackWeek: Int?
    ): Row? {
        val name = firstString(
            lesson,
            listOf("name", "displayCourseName", "courseName", "title")
        ).trim()
        if (name.isEmpty()) {
            notes.add("部分课程记录没有课程名，已跳过")
            return null
        }

        val dayRaw = firstValue(lesson, listOf("dayOfWeek", "weekDay", "day"))
        val day = parseDayOfWeek(dayRaw)
        if (day == null) {
            notes.add("部分课程记录没有可用的星期字段，已跳过")
            return null
        }

        val beginRaw = toInt(firstValue(lesson, listOf("beginNumber", "beginNode", "startSection", "section")))
        if (beginRaw == null || beginRaw < 1) {
            notes.add("部分课程记录没有起始节次，已跳过")
            return null
        }
        val length = toInt(firstValue(lesson, listOf("length", "nodeLength", "sectionLength")))?.coerceAtLeast(1) ?: 1

        val start = beginRaw + offset
        val end = start + length - 1
        if (start < 1 || end > SectionTimes.MAX_SECTIONS) {
            notes.add("部分课程节次超出 1..${SectionTimes.MAX_SECTIONS}，已跳过")
            return null
        }

        val weeksValue = firstValue(lesson, listOf("weeks", "week", "weekStr", "weekList"))
        val weeks = parseWeeks(weeksValue)
        if (weeks == null && isUsable(weeksValue) && fallbackWeek == null) {
            notes.add("部分课程记录周次写法无法识别，已按「每周都上」处理")
        }

        val teacher = firstString(lesson, listOf("teacherName", "teacher", "personName")).trim()
        val location = (
            firstString(lesson, listOf("location", "place", "classroom"))
                .ifBlank { firstString(lesson, listOf("onlineLocation")) }
            ).trim()

        // 课程 id：真实响应里 lessonConfigUuid **每段排课都不一样**（同一门「基础应用英语Ⅰ」
        // 的 3 段排课给了 3 个不同的 uuid），所以它不能当「同一门课」的标识，
        // 否则课程数量会虚高成排课段数（11 门而不是 7 门），单课提醒设置也会各存一份。
        // 优先用真实的数字 courseId（真实样本里只有部分行给了非 0 值），
        // 没有就退回课程名——同一学期内课程名是稳定的。
        val numericCourseId = toInt(firstValue(lesson, listOf("courseId", "courseid", "course_id")))
            ?.takeIf { it > 0 }
        val courseId = numericCourseId?.toString() ?: name

        // 逐周请求时响应里可能不再带 weeks 字段；此时「第 N 周」来自请求参数本身，不算瞎猜
        val weekList = weeks ?: fallbackWeek?.let { listOf(it) } ?: emptyList()
        val campus = readCampus(lesson)
        // key 里带上 sectionGroupId：同一门课在两个校区作息不同时是不同的课块，不能被去重掉
        val key = "$courseId#$day#$start-$end#${weekList.joinToString(",")}#${sectionGroupId.orEmpty()}"
        return Row(
            session = CourseSession(
                key = key,
                courseId = courseId,
                courseName = name,
                teacher = teacher,
                location = location,
                dayOfWeek = day,
                startSection = start,
                endSection = end,
                weeks = weekList,
                sectionGroupId = sectionGroupId,
                campus = campus
            ),
            // 周次既没从响应里读出来、也没有请求参数兜底，才算「不知道」。
            // 不知道就得逐周再抓一遍，才拿得到整学期。
            weeksInferred = weeks == null && fallbackWeek == null
        )
    }

    /**
     * 从 `extend` 字段里挖校区名。
     *
     * 真实响应里没有顶层的 `campusLessonTimeConfigArray`，校区信息藏在每一行的
     * `extend` 字符串里（是**被转义的 JSON 文本**，不是对象）：
     * `"{\"campus\":\"光谷东校区\",\"xsType\":\"\",\"fbzt\":3,\"remark\":false}"`。
     *
     * 早期实现只查顶层的 `campusName`/`campus` 等 key，所以永远读不到校区。
     * 这里两种形态都试：`extend` 是字符串就按 JSON 解析，已经是对象就直接取。
     */
    private fun readCampus(lesson: JSONObject): String? {
        val extend = lesson.opt("extend")
        val holder: JSONObject? = when (extend) {
            is JSONObject -> extend
            is String -> runCatching { JSONObject(extend) }.getOrNull()
            else -> null
        }
        val fromExtend = holder?.let {
            firstString(it, listOf("campus", "campusName", "campusNo", "areaName")).trim()
        }
        if (!fromExtend.isNullOrEmpty()) return fromExtend.takeIf { it.length >= 2 }
        val direct = firstString(lesson, CAMPUS_KEYS).trim()
        return direct.takeIf { it.length >= 2 }
    }

    private fun readMaxWeek(curriculum: JSONObject): Int? {
        val raw = toInt(firstValue(curriculum, listOf("maxWeek", "totalWeek", "weekCount")))
            ?: return null
        return raw.takeIf { it in 1..MAX_WEEK }
    }

    /** 当前教学周。`realCurrentWeek` 是前台显示用的那个，优先取它。 */
    private fun readCurrentWeek(curriculum: JSONObject): Int? {
        val raw = toInt(firstValue(curriculum, listOf("realCurrentWeek", "currentWeek", "nowWeek")))
            ?: return null
        return raw.takeIf { it in 1..MAX_WEEK }
    }

    /** 开学第一周周一；`firstWeekDate` 与 `firstWeekDateReal` 都是毫秒时间戳。 */
    private fun readTermStart(curriculum: JSONObject): LocalDate? {
        for (key in arrayOf("firstWeekDateReal", "firstWeekDate", "startDate", "termStart")) {
            val value: Any? = curriculum.opt(key)
            if (!isUsable(value)) continue
            val text = value?.toString() ?: continue
            parseDate(text)?.let { return it }
        }
        return null
    }

    /**
     * 一份作息表 + 它归属的分组。
     *
     * `groupId == null` 表示「默认作息」，其余是可选分组（多校区 / 特殊周次）。
     * `earlyMorningSection`/`maxLength` 允许每份表各自不同：不同校区早自习安排本来就可以不一样。
     */
    private class SectionTable(
        val groupId: String?,
        val name: String,
        val sections: List<SectionTime>,
        val earlyMorningSection: Int = 0,
        val maxLength: Int = 0,
        /**
         * 原始数组的**总项数**（含末尾那些空串），不是解析出来的条数。
         *
         * 真实数据里 `lessonTimeConfigArray` 常有 `["06:15-08:00", ..., "20:10-20:55", "", ""]`
         * 这种末尾留空的形态：解析时会跳过空串，长度变小。若拿解析后的条数去判断
         * 「有没有早自习那一行」，就会误判成「没有」，把整张课表的时间往前挪一节。
         */
        val rawSlotCount: Int = sections.size
    )

    /**
     * 把 curriculum 里的作息配置全读出来，**不再命中第一组就返回**。
     *
     * 三种来源：
     * 1. `lessonTimeConfigArray`：`["8:00-8:50", ...]`，**不补零**，必须自己补成 "08:00"；
     * 2. `campusLessonTimeConfigArray[]`：多校区变体，key 可能是 `{name, timeConfig[]}`，
     *    也可能是 `{campusName, lessonTimeConfigArray[]}`，两种都得试；
     * 3. `weeksLessonTimeConfigArray[]`：按周次配置的变体。
     *
     * 返回顺序即优先级：调用方拿第一个当默认作息。
     */
    private fun readSectionTables(curriculum: JSONObject): List<SectionTable> {
        val out = ArrayList<SectionTable>()

        curriculum.optJSONArray("lessonTimeConfigArray")?.let { array ->
            val raw = parseTimeConfigArray(array)
            if (raw != null) {
                // maxLength 只在解析阶段用于兜底，不再参与「要不要裁早自习」的判断
                val early = toInt(curriculum.opt("earlyMorningSection")) ?: 0
                val maxLength = toInt(curriculum.opt("maxLength")) ?: 0
                val sections = stripEarlySlots(raw, early, maxLength)
                if (sections != null) {
                    out.add(
                        SectionTable(
                            groupId = null,
                            name = "",
                            sections = sections,
                            // 已经裁掉早自习行了，节次就直接等于 beginNumber，不再整体偏移
                            earlyMorningSection = 0,
                            maxLength = maxLength,
                            rawSlotCount = raw.size
                        )
                    )
                }
            }
        }

        readGroupedTables(curriculum, "campusLessonTimeConfigArray", campus = true, out = out)
        readGroupedTables(curriculum, "weeksLessonTimeConfigArray", campus = false, out = out)
        return out
    }

    private fun readGroupedTables(
        curriculum: JSONObject,
        key: String,
        campus: Boolean,
        out: MutableList<SectionTable>
    ) {
        val groups = curriculum.optJSONArray(key) ?: return
        var unnamed = 0
        for (i in 0 until groups.length()) {
            val group = groups.optJSONObject(i) ?: continue
            val config = group.optJSONArray("timeConfig")
                ?: group.optJSONArray("lessonTimeConfigArray")
                ?: continue
            val raw = parseTimeConfigArray(config) ?: continue
            val early = toInt(group.opt("earlyMorningSection"))
                ?: toInt(curriculum.opt("earlyMorningSection")) ?: 0
            val maxLength = toInt(group.opt("maxLength")) ?: toInt(curriculum.opt("maxLength")) ?: 0
            val sections = stripEarlySlots(raw, early, maxLength) ?: continue

            // 校区名：{name} 或 {campusName}；都没有就按顺序编号，别硬凑一个假名字
            val rawName = firstString(group, listOf("name", "campusName", "campus", "areaName")).trim()
            val weeksLabel = firstString(group, listOf("weeks", "week", "weekStr")).trim()

            val groupId: String
            val displayName: String
            if (campus) {
                unnamed++
                displayName = rawName.ifBlank { "校区$unnamed" }
                groupId = "$CAMPUS_GROUP_PREFIX$displayName"
            } else {
                val label = weeksLabel.ifBlank { "#$i" }
                displayName = "第 $label 周作息"
                groupId = "$WEEKS_GROUP_PREFIX$label"
            }

            out.add(
                SectionTable(
                    groupId = groupId,
                    name = displayName,
                    sections = sections,
                    // 早自习行已经在 stripEarlySlots 里裁掉了，偏移恒为 0
                    earlyMorningSection = 0,
                    maxLength = maxLength,
                    rawSlotCount = raw.size
                )
            )
        }
    }

    /**
     * 按**位置**解析作息数组，不压缩空项。
     *
     * 学习通的 `lessonTimeConfigArray` 是「行号 = 数组下标 + 1」的定长表，
     * 末尾常留空串（真实样本：13 项，前 11 项有效，最后两项 `""`）。
     * 早期实现把空项跳过再紧凑排列，等于把整张表往前挪，
     * 结果第 1 节被认成早自习时间（`06:15-08:00`），后面每一节都错位。
     *
     * 所以这里保留位置：内部的空项记为 null。只有**尾部**空项被去掉（它们本来就没有行），
     * 中间出现空项说明这份配置不可信，返回 null 让调用方回退。
     */
    private fun parseTimeConfigArray(array: JSONArray): List<SectionTime?>? {
        val total = array.length()
        if (total < SectionTimes.MIN_SECTIONS) return null
        val slots = ArrayList<SectionTime?>(total)
        for (i in 0 until total) {
            val item = array.opt(i)
            if (item !is String) {
                slots.add(null)
                continue
            }
            val dash = item.indexOf('-')
            if (dash <= 0) {
                // 空串 / 占位符都当空行，不当错误
                slots.add(null)
                continue
            }
            val start = normalizeTime(item.substring(0, dash))
            val end = normalizeTime(item.substring(dash + 1))
            slots.add(if (start == null || end == null) null else SectionTime(start, end))
        }
        while (slots.isNotEmpty() && slots.last() == null) slots.removeAt(slots.lastIndex)
        if (slots.isEmpty()) return null
        // 中间有空行就无法保证「下标 + 1 = 行号」，宁可让上层回退也不要错位
        if (slots.any { it == null }) return null
        return slots
    }

    /**
     * 去掉早自习占用的前 [early] 行，返回「第 1 节 = 08:15」这种从用户视角开始的表。
     *
     * 学习通的公式是 `行号 = beginNumber + earlyMorningSection`，而 `beginNumber` 从 1 开始，
     * 也就是说第 1..early 行永远只可能是早自习/自习，不承载普通课。
     * 把这些行裁掉之后，`beginNumber` 就直接等于节次，不用再整体偏移；
     * 而且用户看到的「一天 10 节课」也是裁掉之后的 10 节，不会多出一个 06:15 的空行。
     */
    private fun stripEarlySlots(
        slots: List<SectionTime?>,
        early: Int,
        maxLength: Int
    ): List<SectionTime>? {
        val real = slots.mapNotNull { it }
        if (early <= 0) return real.takeIf { it.isNotEmpty() }
        // 行数不够「早自习 + 至少一节课」，说明这份配置没有早自习行，不能裁
        if (slots.size < early + 1) return real.takeIf { it.isNotEmpty() }
        // 注意：这里**不能**再拿 maxLength 当门槛。真实样本里 maxLength=12 而数组只有
        // 11 项（existMaxLength=10 才是真正在用的节数），按 maxLength 判断会误以为
        // 「行数不够、没有早自习」，于是整张表不裁，第 1 节又变回 06:15。
        // 公式 row = beginNumber + earlyMorningSection 决定了前 early 行永远被跳过，
        // 只要行数够就开始裁。
        return slots.drop(early).mapNotNull { it }.takeIf { it.isNotEmpty() }
    }

    // ------------------------------------------------------------------ 定位 JSON

    /** 响应可能是纯 JSON、JSONP、或者课表页 HTML 里内嵌的 `var lessonList = [...]`。 */
    private fun collectRoots(raw: String): List<Any> {
        val out = ArrayList<Any>()
        val text = raw.trim().removePrefix("\uFEFF")
        if (text.isEmpty()) return out

        parseJsonValue(text)?.let { out.add(it) }
        if (out.isNotEmpty()) return out

        // JSONP / 前置垃圾（while(1); 之类）
        val head = text.indexOfFirst { it == '{' || it == '[' }
        val tail = text.indexOfLast { it == '}' || it == ']' }
        if (head >= 0 && tail > head) {
            parseJsonValue(text.substring(head, tail + 1))?.let { out.add(it) }
        }
        if (out.isNotEmpty()) return out

        out.addAll(extractInlineJson(text))
        return out
    }

    private fun parseJsonValue(slice: String): Any? = runCatching {
        val value = JSONTokener(slice).nextValue()
        if (value is JSONObject || value is JSONArray) value else null
    }.getOrNull()

    /** 从 HTML/JS 里抠出平衡的内联 JSON 容器。 */
    private fun extractInlineJson(text: String): List<Any> {
        val out = ArrayList<Any>()
        val limit = minOf(text.length, 400_000)
        var i = 0
        var attempts = 0
        while (i < limit && out.size < 30 && attempts < 4_000) {
            val ch = text[i]
            if (ch == '[' || ch == '{') {
                attempts++
                val end = matchBalanced(text, i, limit)
                if (end > i && end - i > 8) {
                    val parsed = parseJsonValue(text.substring(i, end + 1))
                    if (parsed != null) {
                        out.add(parsed)
                        i = end + 1
                        continue
                    }
                }
            }
            i++
        }
        return out
    }

    /**
     * 从 [start] 的括号开始找配对的结束括号。尊重字符串字面量（含单引号 JS 字符串）与转义，
     * 否则课程名里的「]」会把切片截断。
     */
    private fun matchBalanced(text: String, start: Int, limit: Int): Int {
        val open = text[start]
        val close = if (open == '[') ']' else '}'
        var depth = 0
        var i = start
        var inString = false
        var quote = ' '
        while (i < limit) {
            val c = text[i]
            if (inString) {
                when {
                    c == '\\' -> i++
                    c == quote -> inString = false
                }
            } else {
                when (c) {
                    '"', '\'' -> {
                        inString = true
                        quote = c
                    }
                    open -> depth++
                    close -> {
                        depth--
                        if (depth == 0) return i
                    }
                }
            }
            i++
        }
        return -1
    }

    /** 收集所有 JSON 数组以及它们的键名，供后面挑选最像课表的那个。 */
    private fun collectArrays(node: Any?, out: MutableList<Pair<String, JSONArray>>, hint: String, depth: Int = 0) {
        if (depth > 8) return
        when (node) {
            is JSONObject -> {
                val keys = node.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val value = node.opt(key)
                    if (value is JSONArray) out.add(key to value)
                    if (value is JSONObject || value is JSONArray) collectArrays(value, out, key, depth + 1)
                }
            }
            is JSONArray -> {
                out.add(hint to node)
                for (i in 0 until minOf(node.length(), 50)) {
                    val value = node.opt(i)
                    if (value is JSONObject || value is JSONArray) collectArrays(value, out, hint, depth + 1)
                }
            }
        }
    }

    // ------------------------------------------------------------------ 单条课表记录

    private fun parseLessonArray(
        array: JSONArray,
        hint: String,
        notes: MutableSet<String>,
        inferred: Inferred
    ): List<CourseSession> {
        val byKey = LinkedHashMap<String, CourseSession>()
        var skipped = 0
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i)
            if (item == null) {
                skipped++
                continue
            }
            val session = parseLesson(item, notes)
            if (session == null) {
                skipped++
            } else {
                byKey[session.key] = session
                // 通用结构里周次读不出来时 weeks 是空的；后续需要逐周抓才知道真实周次
                if (session.weeks.isEmpty()) inferred.value = true
            }
        }
        if (skipped > 0) {
            notes.add("候选容器「${hint.ifBlank { "?" }}」里 $skipped 条记录字段不全，已跳过（见 Logcat ChaoxingSync）")
            Log.w(TAG, "容器 $hint 跳过 $skipped 条记录")
        }
        return byKey.values.toList()
    }

    private fun parseLesson(o: JSONObject, notes: MutableSet<String>): CourseSession? {
        val name = firstString(o, NAME_KEYS).trim()
        if (name.isEmpty()) {
            notes.add("部分记录没有课程名，已跳过")
            return null
        }

        val dayRaw = firstValue(o, DAY_KEYS)
        val dayOfWeek = parseDayOfWeek(dayRaw)
        if (dayOfWeek == null) {
            notes.add("部分记录找不到可用的星期字段，已跳过")
            return null
        }
        if (dayRaw is Number && dayRaw.toInt() == 0) {
            notes.add("有记录的星期字段为 0，已按周日处理")
        }

        val range = parseSectionRange(o)
        if (range == null) {
            notes.add("部分记录找不到可用的节次字段，已跳过")
            return null
        }
        val start = range.first
        val end = range.second
        if (start < 1 || end > SectionTimes.MAX_SECTIONS) {
            notes.add("部分记录节次超出 1..${SectionTimes.MAX_SECTIONS} 范围，已跳过")
            return null
        }

        val weeks = parseWeeks(firstValue(o, WEEKS_KEYS))
        if (weeks == null && firstValue(o, WEEKS_KEYS) != null) {
            notes.add("部分记录的周次写法无法识别，已按「每周都上」处理")
        }

        val courseId = firstString(o, ID_KEYS).trim().ifBlank { name }
        val teacher = firstString(o, TEACHER_KEYS).trim()
        val location = firstString(o, LOCATION_KEYS).trim()
        val weekList = weeks ?: emptyList()

        // key 要稳定：同一门课同一时段同一周次集合视为同一条，重复数组不会重复排课
        val key = "$courseId#$dayOfWeek#$start-$end#${weekList.joinToString(",")}"
        return CourseSession(
            key = key,
            courseId = courseId,
            courseName = name,
            teacher = teacher,
            location = location,
            dayOfWeek = dayOfWeek,
            startSection = start,
            endSection = end,
            weeks = weekList
        )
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

    // ------------------------------------------------------------------ 节次

    /** 支持 startSection/endSection 分开给，也支持 "第1-2节" / "1-2" / 单数字 / [1,2]。 */
    fun parseSectionRange(o: JSONObject): Pair<Int, Int>? {
        val startRaw = firstValue(o, START_SECTION_KEYS)
        // 字符串/数组形态先整体解析，否则 "第1-2节" 会被 toInt 截成单节 1
        if (startRaw is String || startRaw is JSONArray || startRaw is Collection<*>) {
            parseSectionRangeValue(startRaw)?.let { return it }
        }
        val startInt = toInt(startRaw)
        if (startInt != null && startInt >= 1) {
            val endInt = toInt(firstValue(o, END_SECTION_KEYS))
            // 结束节次比开始还小，说明字段顺序反了或者脏数据：退回单节，别丢整条
            return startInt to (if (endInt != null && endInt >= startInt) endInt else startInt)
        }
        return parseSectionRangeValue(firstValue(o, SECTION_RANGE_KEYS))
            ?: parseSectionRangeValue(startRaw)
    }

    fun parseSectionRangeValue(value: Any?): Pair<Int, Int>? {
        val ints = ArrayList<Int>()
        collectInts(value, ints)
        val valid = ints.filter { it in 1..SectionTimes.MAX_SECTIONS }
        if (valid.isEmpty()) return null
        return valid.min() to valid.max()
    }

    private fun collectInts(value: Any?, out: MutableList<Int>) {
        when (value) {
            null, JSONObject.NULL -> Unit
            is Number -> out.add(value.toInt())
            is Boolean -> Unit
            is JSONArray -> for (i in 0 until value.length()) collectInts(value.opt(i), out)
            is Collection<*> -> value.forEach { collectInts(it, out) }
            is String -> REGEX_INT.findAll(normalizeDigits(value)).forEach { m ->
                m.value.toIntOrNull()?.let { out.add(it) }
            }
        }
    }

    // ------------------------------------------------------------------ 周次

    /** 支持 [1,2,3]、"1-16"、"1,3,5-8"、"第1-16周"、单数字；识别不了返回 null。 */
    fun parseWeeks(value: Any?): List<Int>? {
        val collected = sortedSetOf<Int>()
        collectWeeks(value, collected)
        return if (collected.isEmpty()) null else collected.toList()
    }

    private fun collectWeeks(value: Any?, out: MutableSet<Int>) {
        when (value) {
            null, JSONObject.NULL -> Unit
            is Number -> addWeek(value.toInt(), out)
            is Boolean -> Unit
            is JSONArray -> for (i in 0 until value.length()) collectWeeks(value.opt(i), out)
            is Collection<*> -> value.forEach { collectWeeks(it, out) }
            is String -> {
                val normalized = normalizeDigits(value)
                // 先按分隔符切开，再逐段处理 "a-b" 区间写法
                normalized.split(',', '，', ';', '；', '、', ' ', '\t', '\n', '/')
                    .filter { it.isNotBlank() }
                    .forEach { token -> addWeekToken(token, out) }
            }
            else -> addWeekToken(value.toString(), out)
        }
    }

    private fun addWeekToken(token: String, out: MutableSet<Int>) {
        // 单周/双周是常见写法，必须落在区间展开之后再筛，否则 "1-16单周" 会被当成整段
        val parity = when {
            token.contains("单") || token.contains("odd", ignoreCase = true) -> 1
            token.contains("双") || token.contains("even", ignoreCase = true) -> 0
            else -> -1
        }
        val rangeSep = token.indexOfFirst { it == '-' || it == '~' }
        if (rangeSep > 0) {
            val from = toInt(token.substring(0, rangeSep))
            val to = toInt(token.substring(rangeSep + 1))
            if (from != null && to != null) {
                val lo = minOf(from, to)
                val hi = maxOf(from, to)
                if (hi - lo <= MAX_WEEK) {
                    for (w in lo..hi) {
                        if (parity >= 0 && w % 2 != parity) continue
                        addWeek(w, out)
                    }
                    return
                }
            }
        }
        REGEX_INT.findAll(token).forEach { m ->
            val week = m.value.toIntOrNull() ?: return@forEach
            if (parity >= 0 && week % 2 != parity) return@forEach
            addWeek(week, out)
        }
    }

    private fun addWeek(week: Int, out: MutableSet<Int>) {
        if (week in 1..MAX_WEEK) out.add(week)
    }

    // ------------------------------------------------------------------ 星期

    private val CN_WEEK = mapOf(
        "周一" to 1, "周二" to 2, "周三" to 3, "周四" to 4, "周五" to 5, "周六" to 6, "周日" to 7, "周天" to 7,
        "星期一" to 1, "星期二" to 2, "星期三" to 3, "星期四" to 4, "星期五" to 5, "星期六" to 6, "星期日" to 7, "星期天" to 7,
        "一" to 1, "二" to 2, "三" to 3, "四" to 4, "五" to 5, "六" to 6, "日" to 7, "天" to 7
    )

    private val EN_WEEK = mapOf(
        "MON" to 1, "MONDAY" to 1, "TUE" to 2, "TUESDAY" to 2, "WED" to 3, "WEDNESDAY" to 3,
        "THU" to 4, "THURSDAY" to 4, "FRI" to 5, "FRIDAY" to 5, "SAT" to 6, "SATURDAY" to 6,
        "SUN" to 7, "SUNDAY" to 7
    )

    fun parseDayOfWeek(value: Any?): Int? {
        when (value) {
            null, JSONObject.NULL -> return null
            is Number -> return normalizeDay(value.toInt())
            is String -> {
                val text = normalizeDigits(value).trim()
                if (text.isEmpty()) return null
                if (text.any { it.isDigit() }) {
                    val n = REGEX_INT.find(text)?.value?.toIntOrNull() ?: return null
                    return normalizeDay(n)
                }
                CN_WEEK[text]?.let { return it }
                CN_WEEK[text.replace("星期", "周")]?.let { return it }
                EN_WEEK[text.uppercase()]?.let { return it }
                return null
            }
            else -> return null
        }
    }

    /** 1..7 直接用；0 按周日（很多后台从 0 开始编号）。 */
    private fun normalizeDay(raw: Int): Int? = when (raw) {
        in 1..7 -> raw
        0 -> 7
        else -> null
    }

    // ------------------------------------------------------------------ 学期元信息

    private class Meta {
        var termStart: LocalDate? = null
        var totalWeeks: Int? = null
        var sections: List<SectionTime>? = null
    }

    private fun scanMeta(node: Any?, meta: Meta, depth: Int = 0) {
        if (depth > 4) return
        when (node) {
            is JSONObject -> {
                val keys = node.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val normalized = key.lowercase().replace("_", "")
                    val value = node.opt(key)
                    if (value != null && value != JSONObject.NULL) {
                        if (meta.termStart == null && normalized in TERM_START_KEYS) {
                            parseDate(value.toString())?.let { meta.termStart = it }
                        }
                        if (meta.totalWeeks == null && normalized in TOTAL_WEEK_KEYS) {
                            toInt(value)?.takeIf { it in 1..MAX_WEEK }?.let { meta.totalWeeks = it }
                        }
                        if (meta.sections == null && normalized in SECTION_TABLE_KEYS && value is JSONArray) {
                            parseSectionTable(value)?.let { meta.sections = it }
                        }
                        if (value is JSONObject || value is JSONArray) scanMeta(value, meta, depth + 1)
                    }
                }
            }
            is JSONArray -> for (i in 0 until minOf(node.length(), 20)) {
                scanMeta(node.opt(i), meta, depth + 1)
            }
        }
    }

    /**
     * 通用（非原生）结构里的节次表。
     * 门槛同样是「至少一项」：一天两三节课的学校不该因为条数少就整份丢掉。
     */
    private fun parseSectionTable(array: JSONArray): List<SectionTime>? {
        if (array.length() < SectionTimes.MIN_SECTIONS) return null
        val out = ArrayList<SectionTime>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val start = normalizeTime(firstString(item, listOf("startTime", "start", "beginTime", "begin", "kssj")))
            val end = normalizeTime(firstString(item, listOf("endTime", "end", "finishTime", "jssj", "finish")))
            if (start == null || end == null) continue
            out.add(SectionTime(start, end))
            if (out.size >= SectionTimes.MAX_SECTIONS) break
        }
        return out.takeIf { it.isNotEmpty() }
    }

    /** "8:00" / "08:00:00" / "0800" → "08:00"。 */
    private fun normalizeTime(raw: String): String? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val match = Regex("""(\d{1,2})\s*[:：]\s*(\d{2})""").find(text)
            ?: Regex("""^(\d{2})(\d{2})$""").find(text)
            ?: return null
        val hour = match.groupValues[1].toIntOrNull() ?: return null
        val minute = match.groupValues[2].toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        // 不能用 "%02d:%02d".format(...)：它跟随系统 Locale，阿拉伯语等环境下会写出
        // 非 ASCII 数字，之后 LocalTime.parse 就会解析失败，静默把作息写坏。
        return hour.toString().padStart(2, '0') + ":" + minute.toString().padStart(2, '0')
    }

    private fun parseDate(raw: String): LocalDate? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        text.toLongOrNull()?.let { value ->
            val millis = if (value > 100_000_000_000L) value else value * 1000L
            return runCatching {
                Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate()
            }.getOrNull()
        }
        val match = Regex("""(\d{4})\s*[-/.年]\s*(\d{1,2})\s*[-/.月]\s*(\d{1,2})""").find(text) ?: return null
        val year = match.groupValues[1].toIntOrNull() ?: return null
        val month = match.groupValues[2].toIntOrNull() ?: return null
        val day = match.groupValues[3].toIntOrNull() ?: return null
        return runCatching { LocalDate.of(year, month, day) }.getOrNull()
    }

    // ------------------------------------------------------------------ 小工具

    private fun firstValue(o: JSONObject, keys: List<String>): Any? {
        for (key in keys) {
            if (o.has(key)) {
                val value = o.opt(key)
                if (isUsable(value)) return value
            }
        }
        // 后台命名风格不统一（camelCase / snake_case / 全小写），兜一层大小写无关匹配
        val wanted = keys.map { it.lowercase().replace("_", "") }.toSet()
        val iterator = o.keys()
        while (iterator.hasNext()) {
            val key = iterator.next()
            if (key.lowercase().replace("_", "") in wanted) {
                val value = o.opt(key)
                if (isUsable(value)) return value
            }
        }
        return null
    }

    private fun isUsable(value: Any?): Boolean = when (value) {
        null, JSONObject.NULL -> false
        is String -> value.isNotBlank()
        else -> true
    }

    private fun firstString(o: JSONObject, keys: List<String>): String = when (val value = firstValue(o, keys)) {
        null -> ""
        is String -> value
        is JSONArray -> (0 until value.length()).mapNotNull { value.opt(it)?.toString() }.joinToString(",")
        else -> value.toString()
    }

    private fun toInt(value: Any?): Int? = when (value) {
        null, JSONObject.NULL -> null
        is Number -> value.toInt()
        is Boolean -> null
        is String -> toInt(value)
        else -> null
    }

    private fun toInt(text: String): Int? {
        val trimmed = normalizeDigits(text).trim()
        if (trimmed.isEmpty()) return null
        trimmed.toIntOrNull()?.let { return it }
        trimmed.toDoubleOrNull()?.let { return it.toInt() }
        // "第12节" / "12周" 这类带文字的数字
        return REGEX_INT.find(trimmed)?.value?.toIntOrNull()
    }

    /** 全角数字、全角标点统一成半角，否则 "１－１６" 这类写法全部解析不了。 */
    private fun normalizeDigits(text: String): String {
        if (text.isEmpty()) return text
        val builder = StringBuilder(text.length)
        for (ch in text) {
            when (ch) {
                in '０'..'９' -> builder.append('0' + (ch - '０'))
                '－', '—', '–', '~', '～' -> builder.append('-')
                '，', '、' -> builder.append(',')
                '（', '）' -> builder.append(' ')
                else -> builder.append(ch)
            }
        }
        return builder.toString()
    }
}
