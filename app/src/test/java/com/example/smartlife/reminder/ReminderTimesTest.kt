package com.example.smartlife.reminder

import com.example.smartlife.model.AppData
import com.example.smartlife.model.CourseSession
import com.example.smartlife.model.ReminderSettings
import com.example.smartlife.model.SectionTime
import com.example.smartlife.model.SectionTimes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * [computeReminderTimes] 的纯 JVM 单测。不依赖 Android API，时区显式传入。
 *
 * 时间基准：termStart = 2026-03-02（周一，第 1 周），
 * `SectionTimes.DEFAULT` 第 1 节 = 08:00-08:45。
 */
class ReminderTimesTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val termStart: LocalDate = LocalDate.of(2026, 3, 2)

    /** 周一第 1 节的高等数学（08:00-08:45）。weeks 为空表示每周都上。 */
    private fun mondayData(reminder: ReminderSettings = ReminderSettings()) = AppData(
        sessions = listOf(
            CourseSession(
                key = "k1",
                courseId = "c1",
                courseName = "高等数学",
                teacher = "张老师",
                location = "教三-201",
                dayOfWeek = 1,
                startSection = 1,
                endSection = 1
            )
        ),
        sections = SectionTimes.DEFAULT,
        termStart = termStart,
        reminder = reminder
    )

    /** 便利方法：把本地时间按测试固定时区换算成毫秒。 */
    private fun LocalDateTime.millis(): Long = atZone(zone).toInstant().toEpochMilli()

    @Test
    fun emptyTimetable_returnsEmpty() {
        val planned = computeReminderTimes(AppData(), LocalDateTime.of(2026, 3, 2, 7, 0), zone = zone)
        assertTrue(planned.isEmpty())
    }

    @Test
    fun disabledReminder_returnsEmpty() {
        val data = mondayData(ReminderSettings(enabled = false))
        val planned = computeReminderTimes(data, LocalDateTime.of(2026, 3, 2, 7, 0), zone = zone)
        assertTrue(planned.isEmpty())
    }

    /**
     * 提前量已经把提醒时间推到过去时不补发：
     * 07:50 时看 08:00 的课，15 分钟提前量的 07:45 已经过去，今天这条必须被跳过，
     * 而不是排到 07:45（会立刻触发）或 now（会立刻触发）。
     */
    @Test
    fun remindAtAlreadyPassed_isSkipped() {
        val now = LocalDateTime.of(2026, 3, 2, 7, 50)
        val planned = computeReminderTimes(mondayData(), now, zone = zone)

        assertTrue("不应该有任何已过去或位于 now 的提醒", planned.all { it.first > now.millis() })
        assertTrue(
            "今天的课应被跳过",
            planned.none { it.second.date == termStart }
        )
        // 下周一 07:45 仍然要排上，说明只是跳过单条而不是整体罢工。
        assertEquals(termStart.plusWeeks(1), planned.first().second.date)
        assertEquals(LocalDateTime.of(2026, 3, 9, 7, 45).millis(), planned.first().first)
    }

    /** 边界：提醒时间正好等于 now 时不排（严格晚于才排），避免启动瞬间弹过期通知。 */
    @Test
    fun remindAtExactlyNow_isSkipped() {
        val now = LocalDateTime.of(2026, 3, 2, 7, 45)
        val planned = computeReminderTimes(mondayData(), now, zone = zone)

        assertTrue(planned.all { it.first > now.millis() })
        assertTrue(planned.none { it.second.date == termStart })
    }

    /** 提前量小于「距上课时间」时正常排上，且触发点 = 上课时间 - 提前量。 */
    @Test
    fun remindAtInFuture_isScheduledWithLead() {
        val now = LocalDateTime.of(2026, 3, 2, 7, 0)
        val planned = computeReminderTimes(mondayData(), now, zone = zone)

        val (trigger, occurrence) = planned.first()
        assertEquals(termStart, occurrence.date)
        assertEquals(LocalDateTime.of(2026, 3, 2, 7, 45).millis(), trigger)
        assertEquals(occurrence.start.minusMinutes(15), LocalDateTime.of(2026, 3, 2, 7, 45))
    }

    /**
     * 课程级提前量优先于默认值。这里用「是否被跳过」来区分，避免只是数值相等：
     * 07:30 时，默认 15 分钟 → 07:45 还没到（今天排上）；
     * 课程级 40 分钟 → 07:20 已过去（今天跳过）。
     */
    @Test
    fun perCourseLead_overridesDefaultLead() {
        val now = LocalDateTime.of(2026, 3, 2, 7, 30)

        val withDefault = computeReminderTimes(
            mondayData(ReminderSettings(defaultLeadMinutes = 15)),
            now,
            zone = zone
        )
        assertEquals("默认提前量应排上今天这条", termStart, withDefault.first().second.date)
        assertEquals(LocalDateTime.of(2026, 3, 2, 7, 45).millis(), withDefault.first().first)

        val withOverride = computeReminderTimes(
            mondayData(
                ReminderSettings(
                    defaultLeadMinutes = 15,
                    perCourseLeadMinutes = mapOf("c1" to 40)
                )
            ),
            now,
            zone = zone
        )
        assertTrue("课程级 40 分钟应让今天 07:20 的提醒落在过去而被跳过", withOverride.none { it.second.date == termStart })
        assertEquals(termStart.plusWeeks(1), withOverride.first().second.date)
        assertEquals(LocalDateTime.of(2026, 3, 9, 7, 20).millis(), withOverride.first().first)
    }

    /** 视野窗口生效：horizon 之外的提醒不排。 */
    @Test
    fun horizonDays_limitsSchedulingWindow() {        val now = LocalDateTime.of(2026, 3, 2, 7, 0)

        // horizonDays = 1 的截止点是 03-03 07:00，只容得下今天 07:45 那一条。
        val sameDayOnly = computeReminderTimes(mondayData(), now, horizonDays = 1, zone = zone)
        assertEquals(1, sameDayOnly.size)
        assertEquals(termStart, sameDayOnly.first().second.date)

        val oneWeek = computeReminderTimes(mondayData(), now, horizonDays = 7, zone = zone)
        assertEquals("07:00 + 7 天 = 03-09 07:00，早于 03-09 07:45", 1, oneWeek.size)

        val threeWeeks = computeReminderTimes(mondayData(), now, horizonDays = 21, zone = zone)
        assertTrue("更长的视野要排到更多次课", threeWeeks.size > oneWeek.size)
    }

    /** 同一次上课只出现一次，且结果按触发时间升序。 */
    @Test
    fun occurrencesAreUniqueAndSorted() {
        val now = LocalDateTime.of(2026, 3, 2, 7, 0)
        val planned = computeReminderTimes(mondayData(), now, zone = zone)

        assertTrue("应该有多次课", planned.size > 1)
        assertEquals(
            "同一 (课程, 日期) 不应重复",
            planned.size,
            planned.map { it.second.session.key to it.second.date }.toSet().size
        )
        assertEquals(
            "闹钟 id 不应重复（否则会互相覆盖）",
            planned.size,
            planned.map { ReminderIds.of(it.second) }.toSet().size
        )
        assertEquals("结果必须按触发时间升序", planned.sortedBy { it.first }, planned)
    }

    /** 每节课的提前量独立计算：两门课提前量不同时各自算各自的触发点。 */
    @Test
    fun differentCourses_useTheirOwnLead() {
        val data = AppData(
            sessions = listOf(
                CourseSession(
                    key = "k1", courseId = "c1", courseName = "高数",
                    dayOfWeek = 1, startSection = 1, endSection = 1
                ),
                CourseSession(
                    key = "k2", courseId = "c2", courseName = "英语",
                    dayOfWeek = 1, startSection = 2, endSection = 2
                )
            ),
            sections = listOf(
                SectionTime("08:00", "08:45"),
                SectionTime("08:55", "09:40"),
                SectionTime("10:00", "10:45"),
                SectionTime("10:55", "11:40")
            ),
            termStart = termStart,
            reminder = ReminderSettings(
                defaultLeadMinutes = 10,
                perCourseLeadMinutes = mapOf("c2" to 30)
            )
        )
        val now = LocalDateTime.of(2026, 3, 2, 7, 0)
        val planned = computeReminderTimes(data, now, horizonDays = 1, zone = zone)

        assertEquals(2, planned.size)
        assertEquals(LocalDateTime.of(2026, 3, 2, 7, 50).millis(), planned[0].first) // 08:00 - 10
        assertEquals(LocalDateTime.of(2026, 3, 2, 8, 25).millis(), planned[1].first) // 08:55 - 30
    }

    /** requestCode/通知 id 的算法：同一天同一节课稳定，不同日期不同。 */
    @Test
    fun reminderIds_areStableAndDateSpecific() {
        val a = ReminderIds.of("k1", "2026-03-02")
        val b = ReminderIds.of("k1", "2026-03-02")
        val c = ReminderIds.of("k1", "2026-03-09")

        assertEquals(a, b)
        assertNotEquals(a, c)
    }
}
