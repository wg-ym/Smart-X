package com.example.smartlife

import com.example.smartlife.model.AppData
import com.example.smartlife.model.CourseSession
import com.example.smartlife.model.SectionGroup
import com.example.smartlife.model.SectionTime
import com.example.smartlife.model.SectionTimes
import com.example.smartlife.schedule.ScheduleCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/**
 * 多校区作息：同一所学校不同校区上课时间不同，每门课要按自己那套作息算时间。
 */
class MultiGroupScheduleTest {

    private val eastSections = listOf(
        SectionTime("08:00", "08:45"),
        SectionTime("08:55", "09:40"),
        SectionTime("10:00", "10:45")
    )

    private val westSections = listOf(
        SectionTime("08:30", "09:20"),
        SectionTime("09:25", "10:15"),
        SectionTime("10:20", "11:10"),
        SectionTime("11:15", "12:05")
    )

    private fun session(
        key: String,
        courseId: String,
        dayOfWeek: Int,
        start: Int,
        end: Int,
        groupId: String? = null
    ) = CourseSession(
        key = key,
        courseId = courseId,
        courseName = courseId,
        teacher = "",
        location = "",
        dayOfWeek = dayOfWeek,
        startSection = start,
        endSection = end,
        weeks = emptyList(),
        sectionGroupId = groupId
    )

    private fun data(sessions: List<CourseSession>, extraGroups: List<SectionGroup>) = AppData(
        sessions = sessions,
        courses = emptyList(),
        sections = eastSections,
        sectionGroups = extraGroups,
        termStart = LocalDate.of(2026, 3, 2),
        totalWeeks = 20
    )

    @Test
    fun sessionWithoutGroupUsesDefaultSections() {
        val east = session("e1", "东课", 1, 1, 2)
        val appData = data(listOf(east), emptyList())

        val occurrence = ScheduleCalculator.occurrencesForDate(appData, LocalDate.of(2026, 3, 2)).single()
        assertEquals("08:00", occurrence.start.toLocalTime().toString().take(5))
        assertEquals("09:40", occurrence.end.toLocalTime().toString().take(5))
    }

    @Test
    fun sessionWithGroupUsesThatGroupsSections() {
        val west = session("w1", "西课", 1, 1, 2, groupId = "campus:西校区")
        val appData = data(listOf(west), listOf(SectionGroup("campus:西校区", "西校区", westSections)))

        val occurrence = ScheduleCalculator.occurrencesForDate(appData, LocalDate.of(2026, 3, 2)).single()
        assertEquals("08:30", occurrence.start.toLocalTime().toString().take(5))
        assertEquals("10:15", occurrence.end.toLocalTime().toString().take(5))
    }

    @Test
    fun unknownGroupIdFallsBackToDefault() {
        // 分组被删掉（例如重新同步后校区改名）不能让课消失或崩，退回默认作息
        val orphan = session("x1", "孤儿课", 1, 1, 1, groupId = "campus:已取消的校区")
        val appData = data(listOf(orphan), emptyList())

        val occurrence = ScheduleCalculator.occurrencesForDate(appData, LocalDate.of(2026, 3, 2)).single()
        assertEquals("08:00", occurrence.start.toLocalTime().toString().take(5))
    }

    @Test
    fun gridSectionCountTakesTheLargestTable() {
        // 西校区 4 节 > 默认 3 节：网格必须铺 4 行，否则第 4 节的课会被截在格子外
        val appData = data(
            listOf(session("w1", "西课", 1, 4, 4, groupId = "campus:西校区")),
            listOf(SectionGroup("campus:西校区", "西校区", westSections))
        )
        assertEquals(4, ScheduleCalculator.gridSectionCount(appData))
    }

    @Test
    fun gridSectionCountRespectsSessionsBeyondEveryTable() {
        // 课表里有第 6 节、但两套作息都只有 3~4 节：也要铺到 6 行，不能把课藏掉
        val appData = data(listOf(session("e9", "超纲课", 1, 6, 6)), emptyList())
        assertEquals(6, ScheduleCalculator.gridSectionCount(appData))
    }

    @Test
    fun primaryGroupIsTheMostUsedOne() {
        val sessions = listOf(
            session("e1", "东课", 1, 1, 2),
            session("w1", "西课", 2, 1, 2, groupId = "campus:西校区"),
            session("w2", "西课", 3, 1, 2, groupId = "campus:西校区")
        )
        val appData = data(sessions, listOf(SectionGroup("campus:西校区", "西校区", westSections)))
        assertEquals("campus:西校区", ScheduleCalculator.primaryGroupId(appData))
    }

    @Test
    fun primaryGroupIsNullWithoutExtraGroups() {
        // 只有一套作息时不显示选择器，界面靠这个 null 判断
        val appData = data(listOf(session("e1", "东课", 1, 1, 2)), emptyList())
        assertNull(ScheduleCalculator.primaryGroupId(appData))
    }

    @Test
    fun sectionTimeOfFollowsTheSessionGroup() {
        val west = session("w1", "西课", 1, 3, 3, groupId = "campus:西校区")
        val appData = data(listOf(west), listOf(SectionGroup("campus:西校区", "西校区", westSections)))

        val time = ScheduleCalculator.sectionTimeOf(appData, west, 3)
        assertEquals("10:20", time.start)
        assertEquals("11:10", time.end)
    }

    @Test
    fun generateTailKeepsSectionLengthAndGap() {
        // 10 节的学校要加到 12 节：新增的两节应该延续最后一节的时长（45 分钟）+ 10 分钟课间
        val ten = (0 until 10).map { i ->
            val startMinute = 8 * 60 + i * 55
            SectionTime(
                String.format(java.util.Locale.ROOT, "%02d:%02d", startMinute / 60, startMinute % 60),
                String.format(java.util.Locale.ROOT, "%02d:%02d", (startMinute + 45) / 60, (startMinute + 45) % 60)
            )
        }
        val twelve = SectionTimes.generateTail(ten, 12)
        assertEquals(12, twelve.size)
        // 第 10 节 16:15-17:00，往后每隔 55 分钟（45 讲 + 10 休息）一节
        assertEquals("17:10", twelve[10].start)
        assertEquals("17:55", twelve[10].end)
        assertEquals("18:05", twelve[11].start)
    }

    @Test
    fun generateTailShrinksWhenTargetIsSmaller() {
        assertEquals(5, SectionTimes.generateTail(eastSections + westSections, 5).size)
    }

    @Test
    fun normalizeKeepsShortTablesInsteadOfPaddingToDefault() {
        // 一天只有 2 节的学校不该被强行补到 12 节
        val two = listOf(SectionTime("08:00", "08:45"), SectionTime("08:55", "09:40"))
        assertEquals(2, SectionTimes.normalize(two).size)
    }
}
