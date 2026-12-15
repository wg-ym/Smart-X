package com.example.smartlife

import com.example.smartlife.chaoxing.TimetableParser
import com.example.smartlife.model.SectionTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * 用**真实学习通响应**做回归测试。
 *
 * 夹具 `chaoxing-week14.json` 是用户真机导出的一次完整 200 响应
 * （`GET /curriculum/getMyLessons?week=14`），11 节课，学校一天 10 节、
 * `earlyMorningSection = 1`、`lessonTimeConfigArray` 13 项末尾留空。
 *
 * 之所以单独建这个文件：之前 30 多个单测全绿，但真实数据一接上就整体错位一节 ——
 * 因为测试用的都是我按自己理解造的假数据。**这条用例的意义就是让它以后不能再这样错**。
 */
class RealResponseParsingTest {

    private fun loadRaw(): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("chaoxing-week14.json")) {
            "缺少真实响应夹具 chaoxing-week14.json"
        }.bufferedReader().use { it.readText() }

    private fun parsed() = checkNotNull(
        TimetableParser.parsePayload(loadRaw(), source = "test", fallbackWeek = 14)
    ) { "真实响应应该能被解析" }

    @Test
    fun parsesAllElevenLessons() {
        assertEquals(11, parsed().snapshot.sessions.size)
    }

    @Test
    fun termStartComesFromFirstWeekDate() {
        // firstWeekDate = 1788710400000 -> 2026-09-07（周一）
        assertEquals(LocalDate.of(2026, 9, 7), parsed().snapshot.termStart)
    }

    @Test
    fun maxWeekIsTwentyFive() {
        assertEquals(25, parsed().maxWeek)
    }

    /**
     * 这是整轮修复的核心断言：一天 10 节，第 1 节 08:15 开始。
     *
     * 修复前：11 个非空项被紧凑排成 1..11 节，第 1 节 = 06:15-08:00（早自习），
     * 于是每一节课的时间都往前错一节。
     */
    @Test
    fun firstSectionStartsAt0815NotEarlyMorning() {
        val sections = checkNotNull(parsed().snapshot.sections)
        assertEquals(10, sections.size)
        assertEquals(SectionTime("08:15", "09:00"), sections[0])
    }

    @Test
    fun lastSectionStartsAt2010() {
        val sections = checkNotNull(parsed().snapshot.sections)
        assertEquals(SectionTime("20:10", "20:55"), sections[9])
    }

    /** 早自习那一行 06:15-08:00 不该出现在任何一节正式课里。 */
    @Test
    fun earlyMorningSlotIsNotUsedAsAClassSection() {
        val sections = checkNotNull(parsed().snapshot.sections)
        assertTrue(
            "作息表里不该有 06:15 开头的节次，实际=${sections.map { it.start }}",
            sections.none { it.start == "06:15" }
        )
    }

    /** 体育Ⅰ：周一 beginNumber=3 length=2 → 第 3-4 节 = 10:20-11:05 / 11:05-12:00 */
    @Test
    fun physicalEducationMapsToSections3And4() {
        val pe = parsed().snapshot.sessions.single { it.courseName == "体育Ⅰ" }
        assertEquals(1, pe.dayOfWeek)
        assertEquals(3, pe.startSection)
        assertEquals(4, pe.endSection)
        assertEquals("10:20", parsed().snapshot.sections!![pe.startSection - 1].start)
    }

    /** Python程序设计：周三 beginNumber=5 length=6 → 第 5-10 节 */
    @Test
    fun pythonCourseSpansSixSections() {
        val py = parsed().snapshot.sessions.single { it.courseName == "Python程序设计" }
        assertEquals(3, py.dayOfWeek)
        assertEquals(5, py.startSection)
        assertEquals(10, py.endSection)
    }

    /** 校区在每行的 extend 里（转义 JSON 文本），不是顶层数组。 */
    @Test
    fun campusIsReadFromExtendField() {
        val campuses = parsed().snapshot.sessions.mapNotNull { it.campus }.toSet()
        assertEquals(setOf("光谷东校区"), campuses)
    }

    /** 真实响应里没有任何 campusLessonTimeConfigArray，所以不该凭空造出作息分组。 */
    @Test
    fun noPhantomSectionGroups() {
        assertEquals(null, parsed().snapshot.sectionGroups)
    }

    /** 每行都带 weeks 字段（值就是请求的那一周）。 */
    @Test
    fun weeksComeFromResponse() {
        val all = parsed().snapshot.sessions
        assertTrue(all.all { it.weeks == listOf(14) })
    }

    @Test
    fun coursesAreDeduplicated() {
        // 11 段排课对应 7 门不同的课
        assertEquals(7, parsed().snapshot.courses.size)
    }
}
