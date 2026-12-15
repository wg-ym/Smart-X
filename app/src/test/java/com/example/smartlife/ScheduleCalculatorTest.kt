package com.example.smartlife

import com.example.smartlife.model.AppData
import com.example.smartlife.model.CourseSession
import com.example.smartlife.model.ReminderSettings
import com.example.smartlife.model.SectionTime
import com.example.smartlife.model.SectionTimes
import com.example.smartlife.schedule.ScheduleCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 课表计算的纯 JVM 单测。termStart = 2026-03-02（周一），第 1 周。
 */
class ScheduleCalculatorTest {

    private val termStart = LocalDate.of(2026, 3, 2)

    private fun sampleData(
        weeks: List<Int> = emptyList(),
        sections: List<SectionTime> = SectionTimes.DEFAULT
    ) = AppData(
        sessions = listOf(
            CourseSession(
                key = "k1",
                courseId = "c1",
                courseName = "高等数学",
                teacher = "张老师",
                location = "教一 301",
                dayOfWeek = 1,
                startSection = 1,
                endSection = 2,
                weeks = weeks
            )
        ),
        sections = sections,
        termStart = termStart
    )

    @Test
    fun weekOfTerm_countsFromFirstMonday() {
        val data = sampleData()
        assertEquals(1, ScheduleCalculator.weekOfTerm(data, termStart))
        assertEquals(1, ScheduleCalculator.weekOfTerm(data, termStart.plusDays(6)))
        assertEquals(2, ScheduleCalculator.weekOfTerm(data, termStart.plusDays(7)))
        assertEquals(3, ScheduleCalculator.weekOfTerm(data, termStart.plusDays(20)))
    }

    @Test
    fun weekOfTerm_isZeroBeforeTermStart() {
        val data = sampleData()
        assertEquals(0, ScheduleCalculator.weekOfTerm(data, termStart.minusDays(1)))
    }

    @Test
    fun weekOfTerm_isOneWhenTermStartMissing() {
        val data = sampleData().copy(termStart = null)
        assertEquals(1, ScheduleCalculator.weekOfTerm(data, LocalDate.of(2026, 8, 1)))
    }

    @Test
    fun occurrencesForDate_matchesWeekdayAndWeek() {
        val data = sampleData(weeks = listOf(1, 2))
        val firstMonday = ScheduleCalculator.occurrencesForDate(data, termStart)
        assertEquals(1, firstMonday.size)
        assertEquals("高等数学", firstMonday[0].courseName)

        // 周二没课
        assertTrue(ScheduleCalculator.occurrencesForDate(data, termStart.plusDays(1)).isEmpty())

        // 第 3 周的周一不在 weeks 里
        assertTrue(ScheduleCalculator.occurrencesForDate(data, termStart.plusDays(14)).isEmpty())
    }

    @Test
    fun occurrencesForDate_emptyWeeksMeansEveryWeek() {
        val data = sampleData(weeks = emptyList())
        assertEquals(1, ScheduleCalculator.occurrencesForDate(data, termStart.plusDays(21)).size)
    }

    @Test
    fun occurrencesForDate_ignoresWeekFilterWhenTermStartMissing() {
        val data = sampleData(weeks = listOf(1)).copy(termStart = null)
        assertEquals(1, ScheduleCalculator.occurrencesForDate(data, LocalDate.of(2026, 9, 7)).size)
    }

    @Test
    fun occurrencesForDate_usesSectionTimes() {
        val sections = listOf(
            SectionTime("09:30", "10:15"),
            SectionTime("10:25", "11:10"),
            SectionTime("11:20", "12:05"),
            SectionTime("13:00", "13:45")
        )
        val data = sampleData(sections = sections)
        val occurrence = ScheduleCalculator.occurrencesForDate(data, termStart).single()
        assertEquals(LocalDateTime.of(termStart, java.time.LocalTime.of(9, 30)), occurrence.start)
        // 第 1-2 节 = 第 2 节的结束时间
        assertEquals(LocalDateTime.of(termStart, java.time.LocalTime.of(11, 10)), occurrence.end)
    }

    @Test
    fun nextOccurrence_skipsOngoingClass() {
        val data = sampleData()
        // 第 1 节 08:00-08:45，第 2 节 08:55-09:40；这里 start=08:00 end=08:45
        val during = LocalDateTime.of(termStart, java.time.LocalTime.of(8, 10))
        val next = ScheduleCalculator.nextOccurrence(data, during)
        assertNotNull(next)
        assertEquals(termStart.plusWeeks(1), next!!.date)
    }

    @Test
    fun currentOccurrence_detectsOngoingClass() {
        val data = sampleData()
        val during = LocalDateTime.of(termStart, java.time.LocalTime.of(8, 10))
        val current = ScheduleCalculator.currentOccurrence(data, during)
        assertNotNull(current)
        assertEquals(termStart, current!!.date)
    }

    @Test
    fun currentOccurrence_isNullAfterClassEnds() {
        val data = sampleData()
        // 第 1-2 节 = 08:00-09:40（第 2 节 08:55-09:40）
        val after = LocalDateTime.of(termStart, java.time.LocalTime.of(9, 50))
        assertNull(ScheduleCalculator.currentOccurrence(data, after))
    }

    @Test
    fun upcoming_respectsLimitAndOrder() {
        val data = AppData(
            sessions = listOf(
                CourseSession("a", "ca", "语文", dayOfWeek = 2, startSection = 3, endSection = 4),
                CourseSession("b", "cb", "数学", dayOfWeek = 1, startSection = 5, endSection = 6)
            ),
            termStart = termStart
        )
        val from = LocalDateTime.of(termStart, java.time.LocalTime.of(0, 0))
        val list = ScheduleCalculator.upcoming(data, from, limit = 3)
        assertEquals(3, list.size)
        assertEquals("数学", list[0].courseName)
        assertEquals("语文", list[1].courseName)
        assertTrue(!list[0].start.isAfter(list[1].start))
    }

    @Test
    fun occurrencesBetween_filtersByWindow() {
        val data = sampleData()
        val from = LocalDateTime.of(termStart, java.time.LocalTime.of(0, 0))
        val to = from.plusDays(7)
        val hits = ScheduleCalculator.occurrencesBetween(data, from, to)
        assertEquals(1, hits.size)
        val none = ScheduleCalculator.occurrencesBetween(data, from.plusHours(20), from.plusHours(21))
        assertTrue(none.isEmpty())
    }

    @Test
    fun weekOccurrences_returnsSevenKeys() {
        val data = sampleData()
        val map = ScheduleCalculator.weekOccurrences(data, termStart)
        assertEquals(7, map.size)
        assertEquals(1, map[1]!!.size)
        assertTrue(map[2]!!.isEmpty())
    }

    @Test
    fun weekOccurrences_acceptsAnyDayOfWeekAsAnchor() {
        val data = sampleData()
        val map = ScheduleCalculator.weekOccurrences(data, termStart.plusDays(3))
        assertEquals(1, map[1]!!.size)
    }

    @Test
    fun formatCountdown_coversMinuteHourDay() {
        val base = LocalDateTime.of(2026, 3, 2, 8, 0)
        assertEquals("30 分钟后", ScheduleCalculator.formatCountdown(base, base.plusMinutes(30)))
        assertEquals("2 小时 15 分后", ScheduleCalculator.formatCountdown(base, base.plusMinutes(135)))
        assertEquals("3 小时后", ScheduleCalculator.formatCountdown(base, base.plusHours(3)))
        assertEquals("2 天后", ScheduleCalculator.formatCountdown(base, base.plusDays(2)))
        assertEquals("1 天 2 小时后", ScheduleCalculator.formatCountdown(base, base.plusHours(26)))
        assertEquals("已开始", ScheduleCalculator.formatCountdown(base, base.minusMinutes(1)))
    }

    @Test
    fun remindAt_subtractsLeadMinutes() {
        val data = sampleData()
        val occurrence = ScheduleCalculator.occurrencesForDate(data, termStart).single()
        assertEquals(
            occurrence.start.minusMinutes(15),
            occurrence.remindAt(15)
        )
    }

    @Test
    fun reminderLeadFor_prefersPerCourseOverride() {
        val settings = ReminderSettings(
            defaultLeadMinutes = 15,
            perCourseLeadMinutes = mapOf("c1" to 45)
        )
        assertEquals(45, settings.leadFor("c1"))
        assertEquals(15, settings.leadFor("c2"))
    }

    @Test
    fun reminderLeadFor_clampsOutOfRange() {
        val settings = ReminderSettings(defaultLeadMinutes = 15, perCourseLeadMinutes = mapOf("x" to -5))
        assertEquals(0, settings.leadFor("x"))
        assertFalse(settings.leadFor("x") < 0)
    }
}
