package com.example.smartlife.data

import com.example.smartlife.model.AppData
import com.example.smartlife.model.AppearancePresets
import com.example.smartlife.model.AppearanceSettings
import com.example.smartlife.model.Course
import com.example.smartlife.model.CourseProgress
import com.example.smartlife.model.CourseSession
import com.example.smartlife.model.ExamItem
import com.example.smartlife.model.ReminderSettings
import com.example.smartlife.model.SectionGroup
import com.example.smartlife.model.SectionTime
import com.example.smartlife.model.SectionTimes
import com.example.smartlife.model.TimetableSnapshot
import com.example.smartlife.model.TodoTask
import com.example.smartlife.model.WorkItem
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 落盘用的 DTO。日期存成 ISO 字符串，避免自定义序列化器。
 *
 * version 6：CourseProgress 新增 tasks（「任务」页里进行中的活动，Python程序设计那类课没有作业页）。
 * version 5：新增 progress / progressSyncedAt（课程进度、作业、考试）。
 * version 4：新增 todos（用户自建待办）。
 * version 3：新增 appearance（主题色/液态玻璃/背景图）；StoredSession 新增 campus。
 * 旧版本数据仍能读（新字段都有默认值），读进来按默认外观处理。
 */
@Serializable
internal data class StoredData(
    val version: Int = 6,
    val sessions: List<StoredSession> = emptyList(),
    val courses: List<StoredCourse> = emptyList(),
    val sections: List<StoredSection> = emptyList(),
    val sectionGroups: List<StoredSectionGroup> = emptyList(),
    val termStart: String? = null,
    val totalWeeks: Int = 20,
    val reminderEnabled: Boolean = true,
    val defaultLeadMinutes: Int = 15,
    val perCourseLead: Map<String, Int> = emptyMap(),
    val sound: Boolean = true,
    val vibrate: Boolean = true,
    val lastSyncAt: Long = 0L,
    val syncSource: String = "",
    val accountName: String = "",
    val appearance: StoredAppearance = StoredAppearance(),
    val todos: List<StoredTodo> = emptyList(),
    val progress: List<StoredProgress> = emptyList(),
    val progressSyncedAt: Long = 0L
)

/** 课程进度 / 作业 / 考试的落盘形态。 */
@Serializable
internal data class StoredProgress(
    val courseId: String = "",
    val clazzId: String = "",
    val cpi: String = "",
    val name: String = "",
    val teacher: String = "",
    val donePoints: Int = 0,
    val totalPoints: Int = 0,
    val works: List<StoredWork> = emptyList(),
    val exams: List<StoredExam> = emptyList(),
    val tasks: List<StoredWork> = emptyList()
)

@Serializable
internal data class StoredWork(
    val id: String = "",
    val title: String = "",
    val status: String = "",
    val dueAt: String? = null,
    val taskUrl: String = ""
)

@Serializable
internal data class StoredExam(
    val id: String = "",
    val title: String = "",
    val status: String = "",
    val remainText: String = "",
    val dueAt: String? = null,
    val tip: String = ""
)


/**
 * 用户自建待办的落盘形态。
 *
 * @param dueAt ISO 本地时间（如 2026-12-13T14:30）；null 表示没有具体时间
 */
@Serializable
internal data class StoredTodo(
    val id: String,
    val title: String,
    val note: String = "",
    val dueAt: String? = null,
    val remindMinutesBefore: Int = 15,
    val courseId: String = "",
    val courseName: String = "",
    val showInTimetable: Boolean = false,
    val done: Boolean = false,
    val createdAt: Long = 0L,
    val doneAt: Long? = null
)

@Serializable
internal data class StoredAppearance(
    val presetId: String = AppearancePresets.DEFAULT_ID,
    val accentColor: Long? = null,
    val glassEnabled: Boolean = true,
    val glassOpacity: Int = 72,
    val backgroundImagePath: String? = null,
    val backgroundOpacity: Int = 100,
    val darkMode: String = AppearanceSettings.DARK_MODE_SYSTEM
)

@Serializable
internal data class StoredCourse(
    val id: String,
    val name: String,
    val teacher: String = "",
    val location: String = ""
)

@Serializable
internal data class StoredSession(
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
)

@Serializable
internal data class StoredSection(val start: String, val end: String)

@Serializable
internal data class StoredSectionGroup(
    val id: String,
    val name: String,
    val sections: List<StoredSection> = emptyList()
)

/**
 * 纯序列化层，无 Android 依赖，单测可直接跑。
 */
object AppDataCodec {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    fun encode(data: AppData): String = json.encodeToString(StoredData.serializer(), data.toStored())

    fun decode(raw: String?): AppData {
        if (raw.isNullOrBlank()) return AppData()
        return runCatching { json.decodeFromString(StoredData.serializer(), raw).toAppData() }
            .getOrElse { AppData() }
    }

    internal fun AppData.toStored(): StoredData = StoredData(
        sessions = sessions.map {
            StoredSession(
                key = it.key,
                courseId = it.courseId,
                courseName = it.courseName,
                teacher = it.teacher,
                location = it.location,
                dayOfWeek = it.dayOfWeek,
                startSection = it.startSection,
                endSection = it.endSection,
                weeks = it.weeks,
                sectionGroupId = it.sectionGroupId,
                campus = it.campus
            )
        },
        courses = courses.map { StoredCourse(it.id, it.name, it.teacher, it.location) },
        sections = SectionTimes.normalize(sections).map { StoredSection(it.start, it.end) },
        sectionGroups = sectionGroups.map { group ->
            StoredSectionGroup(
                id = group.id,
                name = group.name,
                sections = group.sections.map { StoredSection(it.start, it.end) }
            )
        },
        termStart = termStart?.toString(),
        totalWeeks = totalWeeks,
        reminderEnabled = reminder.enabled,
        defaultLeadMinutes = reminder.defaultLeadMinutes,
        perCourseLead = reminder.perCourseLeadMinutes,
        sound = reminder.sound,
        vibrate = reminder.vibrate,
        lastSyncAt = lastSyncAt,
        syncSource = syncSource,
        accountName = accountName,
        appearance = StoredAppearance(
            presetId = appearance.presetId,
            accentColor = appearance.accentColor,
            glassEnabled = appearance.glassEnabled,
            glassOpacity = appearance.glassOpacity,
            backgroundImagePath = appearance.backgroundImagePath,
            backgroundOpacity = appearance.backgroundOpacity,
            darkMode = appearance.darkMode
        ),
        todos = todos.map { todo ->
            StoredTodo(
                id = todo.id,
                title = todo.title,
                note = todo.note,
                dueAt = todo.dueAt?.toString(),
                remindMinutesBefore = todo.remindMinutesBefore,
                courseId = todo.courseId,
                courseName = todo.courseName,
                showInTimetable = todo.showInTimetable,
                done = todo.done,
                createdAt = todo.createdAt,
                doneAt = todo.doneAt
            )
        },
        progress = progress.map { p ->
            StoredProgress(
                courseId = p.courseId,
                clazzId = p.clazzId,
                cpi = p.cpi,
                name = p.name,
                teacher = p.teacher,
                donePoints = p.donePoints,
                totalPoints = p.totalPoints,
                works = p.works.map { w ->
                    StoredWork(
                        id = w.id,
                        title = w.title,
                        status = w.status,
                        dueAt = w.dueAt?.toString(),
                        taskUrl = w.taskUrl
                    )
                },
                exams = p.exams.map { e ->
                    StoredExam(
                        id = e.id,
                        title = e.title,
                        status = e.status,
                        remainText = e.remainText,
                        dueAt = e.dueAt?.toString(),
                        tip = e.tip
                    )
                },
                tasks = p.tasks.map { t ->
                    StoredWork(
                        id = t.id,
                        title = t.title,
                        status = t.status,
                        dueAt = t.dueAt?.toString(),
                        taskUrl = t.taskUrl
                    )
                }
            )
        },
        progressSyncedAt = progressSyncedAt
    )

    internal fun StoredData.toAppData(): AppData = AppData(
        sessions = sessions.mapNotNull { s ->
            runCatching {
                CourseSession(
                    key = s.key,
                    courseId = s.courseId,
                    courseName = s.courseName,
                    teacher = s.teacher,
                    location = s.location,
                    dayOfWeek = s.dayOfWeek,
                    startSection = s.startSection,
                    endSection = s.endSection,
                    weeks = s.weeks,
                    sectionGroupId = s.sectionGroupId,
                    campus = s.campus
                )
            }.getOrNull()
        },
        courses = courses.map { Course(it.id, it.name, it.teacher, it.location) },
        sections = if (sections.isEmpty()) SectionTimes.DEFAULT
        else SectionTimes.normalize(sections.map { SectionTime(it.start, it.end) }),
        sectionGroups = sectionGroups.mapNotNull { group ->
            // 空作息表的组没有意义，丢掉比留着崩掉好；同一 id 只保留第一条
            val list = SectionTimes.normalize(group.sections.map { SectionTime(it.start, it.end) })
            if (group.id.isBlank()) null else SectionGroup(group.id, group.name, list)
        }.distinctBy { it.id },
        termStart = termStart?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() },
        totalWeeks = totalWeeks.coerceIn(1, 30),
        reminder = ReminderSettings(
            enabled = reminderEnabled,
            defaultLeadMinutes = defaultLeadMinutes.coerceIn(0, 24 * 60),
            perCourseLeadMinutes = perCourseLead,
            sound = sound,
            vibrate = vibrate
        ),
        lastSyncAt = lastSyncAt,
        syncSource = syncSource,
        accountName = accountName,
        appearance = AppearanceSettings(
            presetId = if (AppearancePresets.isValid(appearance.presetId)) {
                appearance.presetId
            } else {
                AppearancePresets.DEFAULT_ID
            },
            accentColor = appearance.accentColor,
            glassEnabled = appearance.glassEnabled,
            glassOpacity = appearance.glassOpacity.coerceIn(0, 100),
            backgroundImagePath = appearance.backgroundImagePath?.takeIf { it.isNotBlank() },
            backgroundOpacity = appearance.backgroundOpacity.coerceIn(0, 100),
            darkMode = appearance.darkMode.takeIf { it in AppearanceSettings.DARK_MODES }
                ?: AppearanceSettings.DARK_MODE_SYSTEM
        ),
        todos = todos.mapNotNull { todo ->
            // 标题是唯一必填项，空标题的待办在界面上无法辨认，直接丢弃。
            val title = todo.title.trim()
            if (title.isEmpty()) {
                null
            } else {
                TodoTask(
                    id = todo.id.ifBlank { title },
                    title = title,
                    note = todo.note,
                    dueAt = todo.dueAt?.let {
                        runCatching { java.time.LocalDateTime.parse(it) }.getOrNull()
                    },
                    // 钳到合理范围：负数只有 REMIND_NONE(-1) 合法，其余当默认 15。
                    remindMinutesBefore = when {
                        todo.remindMinutesBefore == TodoTask.REMIND_NONE -> TodoTask.REMIND_NONE
                        todo.remindMinutesBefore in 0..(24 * 60) -> todo.remindMinutesBefore
                        else -> 15
                    },
                    courseId = todo.courseId,
                    courseName = todo.courseName,
                    showInTimetable = todo.showInTimetable,
                    done = todo.done,
                    createdAt = todo.createdAt,
                    doneAt = todo.doneAt
                )
            }
        },
        progress = progress.mapNotNull { p ->
            // 没有 courseId 的记录无法与课程关联，界面也点不进去，直接丢弃。
            if (p.courseId.isBlank()) null
            else CourseProgress(
                courseId = p.courseId,
                clazzId = p.clazzId,
                cpi = p.cpi,
                name = p.name,
                teacher = p.teacher,
                donePoints = p.donePoints.coerceAtLeast(0),
                totalPoints = p.totalPoints.coerceAtLeast(0),
                works = p.works.mapNotNull { w ->
                    // 标题是唯一能让人辨认这条作业的字段，空的没意义。
                    val title = w.title.trim()
                    if (title.isEmpty()) null
                    else WorkItem(
                        id = w.id.ifBlank { p.courseId + "#" + title },
                        courseId = p.courseId,
                        courseName = p.name,
                        title = title,
                        status = w.status,
                        dueAt = w.dueAt?.let {
                            runCatching { java.time.LocalDateTime.parse(it) }.getOrNull()
                        },
                        taskUrl = w.taskUrl
                    )
                },
                exams = p.exams.mapNotNull { e ->
                    val title = e.title.trim()
                    if (title.isEmpty()) null
                    else ExamItem(
                        id = e.id.ifBlank { p.courseId + "#" + title },
                        courseId = p.courseId,
                        courseName = p.name,
                        title = title,
                        status = e.status,
                        remainText = e.remainText,
                        dueAt = e.dueAt?.let {
                            runCatching { java.time.LocalDateTime.parse(it) }.getOrNull()
                        },
                        tip = e.tip
                    )
                },
                tasks = p.tasks.mapNotNull { t ->
                    val title = t.title.trim()
                    if (title.isEmpty()) null
                    else WorkItem(
                        id = t.id.ifBlank { p.courseId + "#task#" + title },
                        courseId = p.courseId,
                        courseName = p.name,
                        title = title,
                        status = t.status,
                        dueAt = t.dueAt?.let {
                            runCatching { java.time.LocalDateTime.parse(it) }.getOrNull()
                        },
                        taskUrl = t.taskUrl
                    )
                }
            )
        }.distinctBy { it.courseId },
        progressSyncedAt = progressSyncedAt
    )

    /** 把一次抓取结果合并进现有数据。空字段不覆盖已有值。 */
    fun merge(current: AppData, snapshot: TimetableSnapshot, now: Long): AppData {
        val sessions = if (snapshot.sessions.isEmpty()) current.sessions else snapshot.sessions
        val courses = if (snapshot.courses.isEmpty()) {
            sessions.map { Course(it.courseId, it.courseName, it.teacher, it.location) }
                .distinctBy { it.id }
        } else snapshot.courses
        return current.copy(
            sessions = sessions,
            courses = courses,
            sections = snapshot.sections?.let { SectionTimes.normalize(it) } ?: current.sections,
            sectionGroups = snapshot.sectionGroups ?: current.sectionGroups,
            termStart = snapshot.termStart ?: current.termStart,
            totalWeeks = snapshot.totalWeeks ?: current.totalWeeks,
            lastSyncAt = now,
            syncSource = snapshot.source.ifBlank { current.syncSource },
            accountName = snapshot.accountName?.takeIf { it.isNotBlank() } ?: current.accountName
        )
    }
}
