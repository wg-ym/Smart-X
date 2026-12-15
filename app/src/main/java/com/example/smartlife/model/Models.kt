package com.example.smartlife.model

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * 一门课程（对应学习通里的课程/班级）。
 */
data class Course(
    val id: String,
    val name: String,
    val teacher: String = "",
    val location: String = ""
)

/**
 * 课表里的一个上课时段。同一门课一周可能出现多段。
 *
 * @param dayOfWeek 1 = 周一 … 7 = 周日（与 java.time.DayOfWeek.value 一致）
 * @param startSection 第几节开始，1 起
 * @param endSection 第几节结束，1 起
 * @param weeks 上课周次（1 起）；空列表表示每周都上
 * @param sectionGroupId 使用哪一套作息表（多校区时不同校区上课时间不同）。
 *   null 表示跟随全局默认的 [AppData.sections]。
 * @param campus 校区名，来自学习通每节课 `extend` 字段里的 `campus`；没有就为 null
 */
data class CourseSession(
    val key: String,
    val courseId: String,
    val courseName: String,
    val teacher: String = "",
    val location: String = "",
    val dayOfWeek: Int,
    val startSection: Int,
    val endSection: Int,
    val weeks: List<Int> = emptyList(),
    val sectionGroupId: String? = null,
    val campus: String? = null
) {
    init {
        require(dayOfWeek in 1..7) { "dayOfWeek 必须在 1..7: $dayOfWeek" }
        require(startSection >= 1) { "startSection 必须 >= 1: $startSection" }
        require(endSection >= startSection) { "endSection($endSection) 不能早于 startSection($startSection)" }
    }
}

/**
 * 一节课的上下课时间（"HH:mm"）。
 */
data class SectionTime(val start: String, val end: String) {

    val startTime: LocalTime get() = parseOr(start, FALLBACK_START)
    val endTime: LocalTime get() = parseOr(end, FALLBACK_END)

    private fun parseOr(raw: String, fallback: LocalTime): LocalTime =
        runCatching { LocalTime.parse(raw.padStart(5, '0')) }.getOrDefault(fallback)

    companion object {
        private val FALLBACK_START: LocalTime = LocalTime.of(8, 0)
        private val FALLBACK_END: LocalTime = LocalTime.of(8, 45)
    }
}

/**
 * 一套作息表。多校区学校每个校区一套，上课时间不同的课通过
 * [CourseSession.sectionGroupId] 指向其中一套。
 *
 * @param id 稳定标识：默认作息为 [SectionTimes.DEFAULT_GROUP_ID]，
 *   从学习通解析出来的校区作息用 `campus:<校区名>`，用户手建的是 `custom:<名字>`
 * @param name 界面上显示的名字，例如「默认作息」「南校区」
 */
data class SectionGroup(
    val id: String,
    val name: String,
    val sections: List<SectionTime>
)

/**
 * 默认作息表（12 节）。用户可在设置里改。
 */
object SectionTimes {

    const val MAX_SECTIONS = 16

    /** 支持的最少节数。低于这个数基本不可能是真实作息，但用户可能真的只需要 4 节。 */
    const val MIN_SECTIONS = 1

    /** 默认作息那一组的固定 id。 */
    const val DEFAULT_GROUP_ID = "default"

    val DEFAULT: List<SectionTime> = listOf(
        SectionTime("08:00", "08:45"),
        SectionTime("08:55", "09:40"),
        SectionTime("10:00", "10:45"),
        SectionTime("10:55", "11:40"),
        SectionTime("14:00", "14:45"),
        SectionTime("14:55", "15:40"),
        SectionTime("16:00", "16:45"),
        SectionTime("16:55", "17:40"),
        SectionTime("19:00", "19:45"),
        SectionTime("19:55", "20:40"),
        SectionTime("20:50", "21:35"),
        SectionTime("21:45", "22:30")
    )

    /**
     * 校正外部传入的作息表：空表回退默认，太多则截断。
     *
     * 注意这里不再强制「至少 4 节」：节数是用户可调的（有些学校一天只有 10 节，
     * 甚至更少），强行补到 4 节会让界面显示出根本不存在的课次。
     * 但同时也不能返回空表——那会让网格高度算成 0。
     */
    fun normalize(list: List<SectionTime>): List<SectionTime> = when {
        list.isEmpty() -> DEFAULT
        list.size > MAX_SECTIONS -> list.take(MAX_SECTIONS)
        else -> list
    }

    fun startOf(sections: List<SectionTime>, section: Int): LocalTime {
        val safe = normalize(sections)
        val index = (section - 1).coerceIn(0, safe.lastIndex)
        return safe[index].startTime
    }

    fun endOf(sections: List<SectionTime>, section: Int): LocalTime {
        val safe = normalize(sections)
        val index = (section - 1).coerceIn(0, safe.lastIndex)
        return safe[index].endTime
    }

    /**
     * 用户要加节次时，按最后一节的时长与默认课间推算后面几节的时间。
     *
     * 比直接抄 [DEFAULT] 更合理：不同学校作息差别很大，抄默认会出现
     * 「第 10 节 08:00」这种明显不对的结果。推算结果用户还可以逐节手改。
     */
    fun generateTail(current: List<SectionTime>, targetCount: Int): List<SectionTime> {
        val base = normalize(current)
        if (base.size >= targetCount) return base.take(targetCount)
        val last = base.last()
        val lastStart = last.startTime
        val lastEnd = last.endTime
        // 一节时长 + 课间；时长非法（结束不晚于开始）时退到 45 分钟
        val duration = java.time.Duration.between(lastStart, lastEnd).toMinutes()
            .takeIf { it in 20..180 } ?: 45L
        val gap = 10L
        val step = duration + gap
        val out = base.toMutableList()
        var cursor = lastStart
        while (out.size < targetCount) {
            cursor = cursor.plusMinutes(step)
            val end = cursor.plusMinutes(duration)
            // 跨过 23:59 就停：再往后加只会得到无意义的第二天时间
            if (end.toSecondOfDay() <= cursor.toSecondOfDay()) break
            out.add(SectionTime(hhmm(cursor), hhmm(end)))
        }
        return out
    }

    /**
     * 手写补零而不是 `"%02d:%02d".format(...)`：后者跟随系统 Locale，
     * 阿拉伯语等环境会输出非 ASCII 数字，写进数据后再被 LocalTime.parse 解析就会坏掉。
     */
    private fun hhmm(time: LocalTime): String {
        val h = time.hour
        val m = time.minute
        return "${if (h < 10) "0" else ""}$h:${if (m < 10) "0" else ""}$m"
    }

    /**
     * 按 id 取一套作息表。找不到就回退到 [fallback]，
     * 避免某个校区被删掉之后整张课表的时间全变成默认值。
     */
    fun resolve(
        groups: List<SectionGroup>,
        groupId: String?,
        fallback: List<SectionTime>
    ): List<SectionTime> {
        if (groupId == null) return normalize(fallback)
        val hit = groups.firstOrNull { it.id == groupId } ?: return normalize(fallback)
        return normalize(hit.sections)
    }
}

/**
 * 一次具体的上课：某个日期 + 某个时段。
 */
data class Occurrence(
    val session: CourseSession,
    val date: LocalDate,
    val start: java.time.LocalDateTime,
    val end: java.time.LocalDateTime
) {
    val courseName: String get() = session.courseName
    val location: String get() = session.location

    /** 该在什么时候提醒。 */
    fun remindAt(leadMinutes: Int): java.time.LocalDateTime = start.minusMinutes(leadMinutes.toLong())
}

/**
 * 提醒相关设置。
 *
 * @param perCourseLeadMinutes 按课程覆盖的提前分钟数，键是 courseId
 */
data class ReminderSettings(
    val enabled: Boolean = true,
    val defaultLeadMinutes: Int = 15,
    val perCourseLeadMinutes: Map<String, Int> = emptyMap(),
    val sound: Boolean = true,
    val vibrate: Boolean = true
) {
    fun leadFor(courseId: String): Int =
        (perCourseLeadMinutes[courseId] ?: defaultLeadMinutes).coerceIn(0, 24 * 60)
}

/**
 * 外观设置：主题色、液态玻璃、背景图。
 *
 * @param presetId 预设主题的 id，见 [AppearancePresets]
 * @param accentColor 用户自定义的主色 ARGB；null 表示跟随预设
 * @param glassEnabled 是否启用液态玻璃（半透明磨砂卡片）
 * @param glassOpacity 玻璃不透明度百分比 0..100，越小越透
 * @param backgroundImagePath 本地背景图的绝对路径；null 表示不用背景图
 * @param backgroundOpacity 背景图不透明度百分比 0..100
 * @param darkMode "system" / "light" / "dark"
 */
data class AppearanceSettings(
    val presetId: String = AppearancePresets.DEFAULT_ID,
    val accentColor: Long? = null,
    val glassEnabled: Boolean = true,
    val glassOpacity: Int = 72,
    val backgroundImagePath: String? = null,
    val backgroundOpacity: Int = 100,
    val darkMode: String = DARK_MODE_SYSTEM
) {
    companion object {
        const val DARK_MODE_SYSTEM = "system"
        const val DARK_MODE_LIGHT = "light"
        const val DARK_MODE_DARK = "dark"

        val DARK_MODES = listOf(DARK_MODE_SYSTEM, DARK_MODE_LIGHT, DARK_MODE_DARK)
    }

    /** 实际要用的主色：用户自定义优先，否则用预设的。 */
    val effectiveAccent: Long get() = accentColor ?: AppearancePresets.accentOf(presetId)
}

/**
 * 内置主题预设。颜色以 ARGB 存储，界面层转成 Compose 的 Color。
 *
 * 放在模型层而不是 UI 层，是因为选中的预设 id 要落盘，
 * 而落盘这一侧（[com.example.smartlife.data.AppDataCodec]）不认识 Compose 类型。
 */
object AppearancePresets {

    data class Preset(
        val id: String,
        val name: String,
        val accent: Long,
        val glow: Long
    )

    const val DEFAULT_ID = "deep_sea"

    val ALL = listOf(
        Preset("deep_sea", "深海蓝", 0xFF1B5590, 0xFF2A9CC0),
        Preset("lagoon", "泻湖青", 0xFF117C74, 0xFF3FC1B0),
        Preset("coral", "珊瑚橙", 0xFFC2553A, 0xFFFF8A6B),
        Preset("kelp", "海藻绿", 0xFF2F7D52, 0xFF6DBE8E),
        Preset("midnight", "午夜紫", 0xFF4A3A78, 0xFF8E7BD6),
        Preset("sand", "浅滩米", 0xFF9A7B4F, 0xFFD8B98A)
    )

    fun accentOf(presetId: String): Long =
        ALL.firstOrNull { it.id == presetId }?.accent ?: ALL.first().accent

    fun glowOf(presetId: String): Long =
        ALL.firstOrNull { it.id == presetId }?.glow ?: ALL.first().glow

    fun nameOf(presetId: String): String =
        ALL.firstOrNull { it.id == presetId }?.name ?: ALL.first().name

    fun isValid(presetId: String): Boolean = ALL.any { it.id == presetId }
}

/**
 * 用户自己建的一条待办。
 *
 * 与课程的区别：课程来自学习通同步、不可编辑；待办全部由用户自己写，
 * 可以只当备忘，也可以挂一个到期时间顺便当闹钟，还能选择是否画进课表。
 *
 * @param dueAt 到期时间。为 null 表示「没有具体时间」，只做清单项，永不提醒
 * @param remindMinutesBefore 提前多少分钟提醒；[REMIND_NONE] 表示不提醒。
 *   只对 [dueAt] 非 null 且未完成的待办有意义
 * @param courseId 可选关联到某门课（用于在详情页和课表里归组）；空串表示不关联
 * @param showInTimetable 是否在课表周视图里画出来。只在 [dueAt] 非 null 时才有位置可画
 * @param done 是否已完成。已完成的待办不再提醒，也不再画进课表
 */
data class TodoTask(
    val id: String,
    val title: String,
    val note: String = "",
    val dueAt: java.time.LocalDateTime? = null,
    val remindMinutesBefore: Int = 15,
    val courseId: String = "",
    val courseName: String = "",
    val showInTimetable: Boolean = false,
    val done: Boolean = false,
    val createdAt: Long = 0L,
    val doneAt: Long? = null
) {
    /** 已经不提醒了：没到时间点、或者明确设成不提醒、或者已完成。 */
    val willRemind: Boolean
        get() = !done && dueAt != null && remindMinutesBefore != REMIND_NONE

    /** 到点后还要不要算「逾期」。已完成的不算。 */
    fun isOverdue(now: java.time.LocalDateTime): Boolean =
        !done && dueAt != null && dueAt.isBefore(now)

    companion object {
        /** [remindMinutesBefore] 取这个值表示「不提醒」。 */
        const val REMIND_NONE = -1

        /** 新建时可选提前量，单位分钟。 */
        val LEAD_CHOICES = listOf(REMIND_NONE, 0, 5, 10, 15, 30, 60, 120)
    }
}

/**
 * 一份作业（学习通「作业」列表里的一条）。
 *
 * @param status 学习通原文，实测只有「未交」「待批阅」「已完成」三种
 * @param dueAt 截止时间。作业列表页**不含**截止时间，只有点进详情页才有
 *   「作答时间:11-03 16:11 至 11-04 23:00」这种文案，且**不带年份**，
 *   解析时按学期起始日补年份；拿不到就是 null
 * @param taskUrl 详情页地址（含一次性 enc），点「查看」时直接用
 */
data class WorkItem(
    val id: String,
    val courseId: String,
    val courseName: String = "",
    val title: String = "",
    val status: String = "",
    val dueAt: LocalDateTime? = null,
    val taskUrl: String = ""
) {
    /** 已完成：既不用催，也不用算倒计时。 */
    val done: Boolean get() = status.contains("已完成")

    /** 还没交——唯一需要提醒的一类。 */
    val undone: Boolean get() = status.contains("未交")

    /** 交上去了但老师没批，不算「欠着」。 */
    val pending: Boolean get() = status.contains("待批阅")
}

/**
 * 一场考试。
 *
 * @param remainText 学习通原文的相对剩余文案，例如「剩余114小时25分钟」。
 *   接口不给绝对时间点，只能按「抓取时刻 + 剩余时长」反推 [dueAt]
 * @param dueAt 折算出来的绝对截止时间；没有剩余文案就是 null
 * @param tip 例如「完成100%任务点可参加考试」
 */
data class ExamItem(
    val id: String,
    val courseId: String,
    val courseName: String = "",
    val title: String = "",
    val status: String = "",
    val remainText: String = "",
    val dueAt: LocalDateTime? = null,
    val tip: String = ""
) {
    val done: Boolean get() = status.contains("已完成")

    /** 还有剩余时间，说明没到截止。 */
    val open: Boolean get() = !done && dueAt != null
}

/**
 * 一门课在学习通上的整体情况：章节任务点进度 + 作业 + 考试。
 *
 * @param donePoints / totalPoints 来自课程列表卡片的「任务点进度: 34/34」
 * @param works 作业清单。实测只有「未交」的那几条才会去查详情页拿截止时间
 * @param exams 考试清单
 * @param tasks 「任务」页里进行中的活动（签到、任务点式作业）。有些课（实测 Python程序设计）
 *   「作业」页是空的，真正的作业挂在这个页面上，所以两者必须分开列，不能混进 [works]
 */
data class CourseProgress(
    val courseId: String,
    val clazzId: String = "",
    val cpi: String = "",
    val name: String = "",
    val teacher: String = "",
    val donePoints: Int = 0,
    val totalPoints: Int = 0,
    val works: List<WorkItem> = emptyList(),
    val exams: List<ExamItem> = emptyList(),
    val tasks: List<WorkItem> = emptyList()
) {
    /**
     * 这门课到底有没有任务点数据。
     *
     * 实测课程列表里只有部分卡片带「任务点进度: N/N」，其余根本没有这个 div（抓出来是 0/0）。
     * 0/0 是「没有数据」而不是「全部完成」，界面必须分开对待 —— 早期把 totalPoints <= 0
     * 算成 100%，结果一门没任务点的课被画成满进度，纯属误导。
     */
    val hasTaskPoints: Boolean get() = totalPoints > 0

    /** 任务点完成百分比；没有任务点时返回 0（此时 [hasTaskPoints] 为 false，界面不该画进度条）。 */
    val percent: Int
        get() = when {
            totalPoints <= 0 -> 0
            else -> (donePoints * 100 / totalPoints).coerceIn(0, 100)
        }

    val undoneWorks: List<WorkItem> get() = works.filter { it.undone }

    /** 这门课里所有还没到期的截止时间（作业 + 考试），按时间升序。 */
    fun upcomingDeadlines(): List<LocalDateTime> =
        (undoneWorks.mapNotNull { it.dueAt } + exams.filter { it.open }.mapNotNull { it.dueAt })
            .sorted()
}

/**
 * 全量本地数据，整体序列化成 JSON 落盘。
 *
 * @param sections 全局默认作息，[CourseSession.sectionGroupId] 为 null 的课用它
 * @param sectionGroups 额外的作息表（多校区），不含默认那一组
 * @param todos 用户自己建的待办
 * @param progress 课程进度 / 作业 / 考试。与课表分开同步，可能比课表旧
 * @param progressSyncedAt 上次同步进度的时间戳
 */
data class AppData(
    val sessions: List<CourseSession> = emptyList(),
    val courses: List<Course> = emptyList(),
    val sections: List<SectionTime> = SectionTimes.DEFAULT,
    val sectionGroups: List<SectionGroup> = emptyList(),
    val termStart: LocalDate? = null,
    val totalWeeks: Int = 20,
    val reminder: ReminderSettings = ReminderSettings(),
    val lastSyncAt: Long = 0L,
    val syncSource: String = "",
    /** 学习通上显示的姓名；同步到就用它，抓不到界面回退显示账号 id */
    val accountName: String = "",
    val appearance: AppearanceSettings = AppearanceSettings(),
    val todos: List<TodoTask> = emptyList(),
    val progress: List<CourseProgress> = emptyList(),
    val progressSyncedAt: Long = 0L
) {
    val hasTimetable: Boolean get() = sessions.isNotEmpty()

    /** 还没做完的待办，按到期时间排。没有时间的排在最后。 */
    fun openTodos(): List<TodoTask> = todos
        .filter { !it.done }
        .sortedWith(compareBy({ it.dueAt == null }, { it.dueAt }, { it.createdAt }))

    /** 某一天的待办：到期时间落在这一天，含已完成的。 */
    fun todosOn(date: LocalDate): List<TodoTask> = todos
        .filter { it.dueAt != null && it.dueAt.toLocalDate() == date }
        .sortedWith(compareBy({ it.dueAt }, { it.createdAt }))

    /** 要画进课表的待办（有具体时间、未完成、用户勾了显示）。 */
    fun timetableTodos(): List<TodoTask> = todos
        .filter { it.showInTimetable && !it.done && it.dueAt != null }

    fun coursesOfDay(dayOfWeek: Int): List<CourseSession> =
        sessions.filter { it.dayOfWeek == dayOfWeek }.sortedBy { it.startSection }

    /** 某条上课时段该用哪套作息表。 */
    fun sectionsFor(session: CourseSession): List<SectionTime> =
        SectionTimes.resolve(sectionGroups, session.sectionGroupId, sections)

    /** 所有作息表（含默认那一组），界面上的选择器用这个。 */
    fun allSectionGroups(): List<SectionGroup> =
        listOf(SectionGroup(SectionTimes.DEFAULT_GROUP_ID, "默认作息", sections)) + sectionGroups

    /** 全部未交作业，按截止时间排；没有截止时间的排最后。 */
    fun undoneWorks(): List<WorkItem> = progress
        .flatMap { it.works }
        .filter { it.undone }
        .sortedWith(compareBy({ it.dueAt == null }, { it.dueAt }))

    /** 还没完成的考试，按截止时间排。 */
    fun openExams(): List<ExamItem> = progress
        .flatMap { it.exams }
        .filter { !it.done }
        .sortedWith(compareBy({ it.dueAt == null }, { it.dueAt }))

    /**
     * 接下来 N 天内要截止的作业与考试，交给提醒模块排闹钟。
     *
     * 只取 `dueAt` 非 null 且还没过的，避免把「没有截止时间」的项混进来。
     */
    fun upcomingDeadlines(now: LocalDateTime, days: Int = 30): List<Pair<LocalDateTime, String>> {
        val limit = now.plusDays(days.toLong())
        val works = progress.flatMap { it.works }
            .filter { it.undone }
            .mapNotNull { w -> w.dueAt?.let { d -> d to (w.courseName + " · " + w.title).trim(' ', '·') } }
        val exams = progress.flatMap { it.exams }
            .filter { !it.done }
            .mapNotNull { e -> e.dueAt?.let { d -> d to (e.courseName + " · " + e.title).trim(' ', '·') } }
        return (works + exams)
            .filter { it.first.isAfter(now) && !it.first.isAfter(limit) }
            .sortedBy { it.first }
    }
}
