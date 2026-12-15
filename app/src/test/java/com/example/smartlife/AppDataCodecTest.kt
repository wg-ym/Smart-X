package com.example.smartlife

import com.example.smartlife.data.AppDataCodec
import com.example.smartlife.model.AppData
import com.example.smartlife.model.AppearancePresets
import com.example.smartlife.model.AppearanceSettings
import com.example.smartlife.model.Course
import com.example.smartlife.model.CourseProgress
import com.example.smartlife.model.CourseSession
import com.example.smartlife.model.ReminderSettings
import com.example.smartlife.model.SectionTime
import com.example.smartlife.model.TimetableSnapshot
import com.example.smartlife.model.WorkItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class AppDataCodecTest {

    private val sample = AppData(
        sessions = listOf(
            CourseSession(
                key = "k1",
                courseId = "c1",
                courseName = "线性代数",
                teacher = "李老师",
                location = "教二 105",
                dayOfWeek = 3,
                startSection = 3,
                endSection = 4,
                weeks = listOf(1, 3, 5)
            )
        ),
        courses = listOf(Course("c1", "线性代数", "李老师", "教二 105")),
        sections = listOf(
            SectionTime("08:30", "09:15"),
            SectionTime("09:25", "10:10"),
            SectionTime("10:20", "11:05"),
            SectionTime("11:15", "12:00")
        ),
        termStart = LocalDate.of(2026, 3, 2),
        totalWeeks = 18,
        reminder = ReminderSettings(
            enabled = false,
            defaultLeadMinutes = 25,
            perCourseLeadMinutes = mapOf("c1" to 40),
            sound = false,
            vibrate = true
        ),
        lastSyncAt = 1_700_000_000_000L,
        syncSource = "unit-test"
    )

    @Test
    fun roundTrip_preservesAllFields() {
        val decoded = AppDataCodec.decode(AppDataCodec.encode(sample))
        assertEquals(sample.sessions, decoded.sessions)
        assertEquals(sample.courses, decoded.courses)
        assertEquals(sample.sections, decoded.sections)
        assertEquals(sample.termStart, decoded.termStart)
        assertEquals(sample.totalWeeks, decoded.totalWeeks)
        assertEquals(sample.reminder, decoded.reminder)
        assertEquals(sample.lastSyncAt, decoded.lastSyncAt)
        assertEquals(sample.syncSource, decoded.syncSource)
    }

    @Test
    fun decode_badJsonFallsBackToEmpty() {
        assertEquals(AppData(), AppDataCodec.decode("{not json"))
        assertEquals(AppData(), AppDataCodec.decode(null))
        assertEquals(AppData(), AppDataCodec.decode(""))
    }

    @Test
    fun appearance_roundTrip() {
        val withAppearance = sample.copy(
            appearance = AppearanceSettings(
                presetId = "lagoon",
                accentColor = 0xFF123456,
                glassEnabled = false,
                glassOpacity = 40,
                backgroundImagePath = "/data/user/0/app/files/appearance/background.jpg",
                backgroundOpacity = 65,
                darkMode = AppearanceSettings.DARK_MODE_DARK
            )
        )
        val decoded = AppDataCodec.decode(AppDataCodec.encode(withAppearance))
        assertEquals(withAppearance.appearance, decoded.appearance)
    }

    @Test
    fun appearance_defaultsWhenMissing() {
        // v2 及更早的数据没有 appearance 字段，读进来必须拿到默认外观而不是崩掉
        val legacy = """
            {"version":2,"sessions":[],"courses":[],"sections":[],
             "termStart":null,"totalWeeks":20,"defaultLeadMinutes":15,
             "perCourseLead":{},"sound":true,"vibrate":true,
             "lastSyncAt":0,"syncSource":"","accountName":""}
        """.trimIndent()
        assertEquals(AppearanceSettings(), AppDataCodec.decode(legacy).appearance)
    }

    @Test
    fun appearance_clampsAndSanitises() {
        val bad = """
            {"version":3,"sessions":[],"courses":[],"sections":[],
             "termStart":null,"totalWeeks":20,"defaultLeadMinutes":15,
             "perCourseLead":{},"sound":true,"vibrate":true,
             "lastSyncAt":0,"syncSource":"","accountName":"",
             "appearance":{"presetId":"no_such_preset","accentColor":null,
               "glassEnabled":true,"glassOpacity":420,
               "backgroundImagePath":"   ","backgroundOpacity":-9,
               "darkMode":"midnight"}}
        """.trimIndent()
        val appearance = AppDataCodec.decode(bad).appearance
        // 未知预设回退默认，避免界面拿不到主色
        assertEquals(AppearancePresets.DEFAULT_ID, appearance.presetId)
        // 百分比越界要夹住，否则 alpha 换算会抛异常
        assertEquals(100, appearance.glassOpacity)
        assertEquals(0, appearance.backgroundOpacity)
        // 全空白的路径等于没设，留着会让 App 每次启动都去 decodeFile 一个空串
        assertNull(appearance.backgroundImagePath)
        assertEquals(AppearanceSettings.DARK_MODE_SYSTEM, appearance.darkMode)
    }

    @Test
    fun merge_keepsAppearance() {
        val withAppearance = sample.copy(
            appearance = AppearanceSettings(presetId = "coral", glassOpacity = 30)
        )
        val merged = AppDataCodec.merge(
            withAppearance,
            TimetableSnapshot(source = "sync"),
            now = 1_800_000_000_000L
        )
        // 同步只该动课表，不该把用户调好的外观重置掉
        assertEquals(withAppearance.appearance, merged.appearance)
    }

    @Test
    fun sessionCampus_roundTrip() {
        val withCampus = sample.copy(
            sessions = listOf(sample.sessions.first().copy(campus = "光谷东校区"))
        )
        val decoded = AppDataCodec.decode(AppDataCodec.encode(withCampus))
        assertEquals("光谷东校区", decoded.sessions.first().campus)
    }

    @Test
    fun decode_dropsInvalidSessionsInsteadOfCrashing() {
        // dayOfWeek = 9 违反 CourseSession 的 require，应被跳过
        val raw = """
            {"version":1,"sessions":[
              {"key":"bad","courseId":"c","courseName":"坏数据","dayOfWeek":9,"startSection":1,"endSection":2},
              {"key":"ok","courseId":"c","courseName":"好数据","dayOfWeek":2,"startSection":1,"endSection":2}
            ],"courses":[],"sections":[]}
        """.trimIndent()
        val decoded = AppDataCodec.decode(raw)
        assertEquals(1, decoded.sessions.size)
        assertEquals("好数据", decoded.sessions[0].courseName)
    }

    @Test
    fun decode_clampsTermLengthAndLead() {
        val raw = """
            {"version":1,"sessions":[],"courses":[],"sections":[],
             "totalWeeks":999,"defaultLeadMinutes":99999}
        """.trimIndent()
        val decoded = AppDataCodec.decode(raw)
        assertEquals(30, decoded.totalWeeks)
        assertEquals(24 * 60, decoded.reminder.defaultLeadMinutes)
    }

    @Test
    fun decode_emptySectionsFallsBackToDefault() {
        val decoded = AppDataCodec.decode("""{"version":1,"sessions":[],"courses":[]}""")
        assertEquals(com.example.smartlife.model.SectionTimes.DEFAULT.size, decoded.sections.size)
    }

    @Test
    fun merge_keepsOldTermStartWhenSnapshotHasNone() {
        val merged = AppDataCodec.merge(sample, TimetableSnapshot(sessions = emptyList()), 1L)
        assertEquals(sample.termStart, merged.termStart)
        assertEquals(sample.sessions, merged.sessions)
        assertEquals(1L, merged.lastSyncAt)
    }

    @Test
    fun merge_derivesCoursesFromSessionsWhenSnapshotHasNoCourses() {
        val newSessions = listOf(
            CourseSession("n1", "nc", "大学英语", location = "外语楼", dayOfWeek = 5, startSection = 1, endSection = 2)
        )
        val merged = AppDataCodec.merge(sample, TimetableSnapshot(sessions = newSessions), 2L)
        assertEquals(newSessions, merged.sessions)
        assertEquals(1, merged.courses.size)
        assertEquals("大学英语", merged.courses[0].name)
        // 用户设置不应被同步覆盖
        assertEquals(sample.reminder, merged.reminder)
    }

    @Test
    fun merge_appliesSnapshotTermStart() {
        val newStart = LocalDate.of(2026, 9, 7)
        val merged = AppDataCodec.merge(sample, TimetableSnapshot(termStart = newStart), 3L)
        assertEquals(newStart, merged.termStart)
    }

    @Test
    fun merge_blankSourceKeepsPrevious() {
        val merged = AppDataCodec.merge(sample, TimetableSnapshot(source = ""), 4L)
        assertEquals("unit-test", merged.syncSource)
    }

    @Test
    fun encodingIsStableForSameInput() {
        assertTrue(AppDataCodec.encode(sample) == AppDataCodec.encode(sample))
    }

    @Test
    fun decode_nullTermStartYieldsNull() {
        val decoded = AppDataCodec.decode("""{"version":1,"sessions":[],"courses":[],"sections":[]}""")
        assertNull(decoded.termStart)
    }

    @Test
    fun courseTasks_roundTrip() {
        // 「任务」页抓到的条目与作业分开存：作业页为空时它们才是唯一的待办来源，
        // 混进 works 会让「未交 N 条」把没有截止时间的任务也算成欠交。
        val withTasks = sample.copy(
            progress = listOf(
                CourseProgress(
                    courseId = "267565428",
                    name = "Python程序设计",
                    teacher = "程琼",
                    donePoints = 264,
                    totalPoints = 264,
                    tasks = listOf(
                        WorkItem(
                            id = "task:5470977",
                            courseId = "267565428",
                            courseName = "Python程序设计",
                            title = "task1 python环境搭建",
                            status = "进行中"
                        )
                    )
                )
            ),
            progressSyncedAt = 1_700_000_500_000L
        )
        val decoded = AppDataCodec.decode(AppDataCodec.encode(withTasks))
        val course = decoded.progress.single()
        assertEquals(1, course.tasks.size)
        assertEquals("task1 python环境搭建", course.tasks[0].title)
        assertEquals("进行中", course.tasks[0].status)
        assertTrue(course.tasks[0].dueAt == null)
        assertTrue(course.works.isEmpty())
        // 任务不算「未交作业」
        assertTrue(course.undoneWorks.isEmpty())
        assertEquals(1_700_000_500_000L, decoded.progressSyncedAt)
    }
}
