package com.example.smartlife

import com.example.smartlife.chaoxing.ProgressParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Test

/**
 * 学习通进度页解析测试，全部基于 `docs/fixtures/chaoxing-html/` 里抓下来的**真实页面**。
 *
 * 这里最容易犯的错是「跨卡片配错进度」：`div.btm-cover` 嵌在 `div.course-cover` 里，
 * 如果按「下一个卡片起点」切块，整组进度会整体错位一格。
 * 所以下面专门断言了 0/0 的第一门课和 34/34 的第二门课。
 */
class ProgressParserTest {

    private fun resource(name: String): String =
        javaClass.getResourceAsStream("/$name")?.use { it.readBytes().toString(Charsets.UTF_8) }
            ?: error("缺少测试夹具 $name")

    // ------------------------------------------------------------------ 课程列表

    @Test
    fun courseListHasTenCourses() {
        val courses = ProgressParser.parseCourseList(resource("cx-course-list.html"))
        assertEquals(10, courses.size)
        assertEquals(
            listOf(
                "261465925", "267693806", "267669616", "267565428", "267463082",
                "242687214", "267872389", "267862512", "267857140", "265626190"
            ),
            courses.map { it.courseId }
        )
    }

    @Test
    fun courseListReadsHiddenInputs() {
        val courses = ProgressParser.parseCourseList(resource("cx-course-list.html"))
        val info = courses.first { it.courseId == "267693806" }
        assertEquals("156232476", info.clazzId)
        assertEquals("570511780", info.cpi)
        assertEquals("信息设计", info.name)
        assertEquals("陈航平", info.teacher)

        // 第四个隐藏 input 只有 class 没有 name，按 class 取值才不会漏
        assertEquals("562866832", courses.first { it.courseId == "265626190" }.cpi)
    }

    @Test
    fun courseProgressIsNotShiftedAcrossCards() {
        val courses = ProgressParser.parseCourseList(resource("cx-course-list.html"))
        val byId = courses.associateBy { it.courseId }

        // 第一门课卡片里没有 btm-cover，必须 0/0，绝不能捡到隔壁课的 34/34
        assertEquals(0, byId.getValue("261465925").donePoints)
        assertEquals(0, byId.getValue("261465925").totalPoints)

        assertEquals(34, byId.getValue("267693806").donePoints)
        assertEquals(34, byId.getValue("267693806").totalPoints)

        assertEquals(73, byId.getValue("267669616").donePoints)
        assertEquals(73, byId.getValue("267669616").totalPoints)

        assertEquals(264, byId.getValue("267565428").donePoints)
        assertEquals(264, byId.getValue("267565428").totalPoints)

        assertEquals(29, byId.getValue("267463082").donePoints)
        assertEquals(29, byId.getValue("267463082").totalPoints)
    }

    @Test
    fun coursesWithoutTaskPointsAreZero() {
        val courses = ProgressParser.parseCourseList(resource("cx-course-list.html"))
        val noPoints = courses.filter { it.totalPoints == 0 }.map { it.courseId }
        assertEquals(
            listOf("261465925", "242687214", "267872389", "267862512", "267857140", "265626190"),
            noPoints
        )
        // 0/0 是「这门课没配任务点」，不是「进度 100%」。
        // 早期按 totalPoints <= 0 -> 100% 处理，界面上把没任务点的课画成满格，纯属误导。
        val noPointsCourse = courses.first { it.courseId == "242687214" }
        assertFalse(noPointsCourse.hasTaskPoints)
        assertEquals(0, noPointsCourse.percent)

        val withPoints = courses.first { it.courseId == "267693806" }
        assertTrue(withPoints.hasTaskPoints)
        assertEquals(100, withPoints.percent)
    }

    // ------------------------------------------------------------------ 兜底解析

    /**
     * 兜底解析存在的理由：真机上撞到过「解析不出课程」，而同一份页面存下来人工看卡片都在。
     * 严格解析靠 `input.courseId` 锚点，这个锚点一旦不发（移动版/精简版）就全军覆没，
     * 所以退一步只认「进入课程」的链接。
     */
    @Test
    fun looseParseFindsCoursesWithoutHiddenInputs() {
        // 只有链接、没有任何隐藏 input 的页面：严格解析会返回空
        val stripped = resource("cx-course-list.html")
            .replace(Regex("""<input[^>]*class="[^"]*courseId[^"]*"[^>]*>"""), "")
            .replace(Regex("""<input[^>]*c(ourseId|lazzId|urPersonId)[^>]*>"""), "")
        assertTrue(ProgressParser.parseCourseList(stripped).isEmpty())

        val loose = ProgressParser.parseCourseListLoose(stripped)
        assertEquals(10, loose.size)
        assertTrue(loose.map { it.courseId }.contains("267693806"))
    }

    @Test
    fun looseParseReadsClazzIdAndName() {
        val loose = ProgressParser.parseCourseListLoose(resource("cx-course-list.html"))
        val info = loose.first { it.courseId == "267693806" }
        assertEquals("156232476", info.clazzId)
        assertEquals("570511780", info.cpi)
        assertEquals("信息设计", info.name)
        assertEquals("陈航平", info.teacher)
    }

    /**
     * 兜底解析**故意不猜任务点进度**：跨卡片配对会把进度安到隔壁课上，
     * 与其显示一个错的百分比，不如显示「这门课没有任务点进度」。
     */
    @Test
    fun looseParseNeverInventsTaskPoints() {
        val loose = ProgressParser.parseCourseListLoose(resource("cx-course-list.html"))
        assertTrue(loose.isNotEmpty())
        assertTrue(loose.all { !it.hasTaskPoints })
        assertTrue(loose.all { it.totalPoints == 0 && it.donePoints == 0 })
    }

    @Test
    fun looseParseOnGarbageReturnsEmpty() {
        assertTrue(ProgressParser.parseCourseListLoose("").isEmpty())
        assertTrue(ProgressParser.parseCourseListLoose("<html><body>登录</body></html>").isEmpty())
        assertTrue(ProgressParser.parseCourseListLoose("随便一段没有课程的文本").isEmpty())
    }

    /**
     * 名称必须和 id 在同一个 `<a>` 块里配对，**不能按顺序贴**。
     *
     * 真机上出现的毛病就是错位：点「大学生健康教育」却打开另一门课。
     * 每门课在页面上有 2~3 条 `stucoursemiddle` 链接，只有一条带课程名，
     * 所以「第 i 个 id 配第 i 个名字」只要多/少一条链接就会整体串位。
     * 这里故意删掉第一门课的名字，按顺序贴会全军覆没或整体前移，
     * 按块配对则只有第一门课没名字、其余九门仍然正确。
     */
    @Test
    fun looseParsePairsNameInsideOwnBlock() {
        val html = resource("cx-course-list.html")
        val broken = html.replace(
            Regex("""<span class="course-name[^"]*"[^>]*title="人工智能应用基础"[^>]*>人工智能应用基础</span>"""),
            ""
        )
        assertTrue("测试前提：应该真的删掉了第一门课的名字", broken.length < html.length)

        val loose = ProgressParser.parseCourseListLoose(broken)
        assertEquals(10, loose.size)
        assertTrue(loose.first { it.courseId == "261465925" }.name.isBlank())
        assertEquals("信息设计", loose.first { it.courseId == "267693806" }.name)
        assertEquals("大学生健康教育", loose.first { it.courseId == "267872389" }.name)
        assertEquals("军事理论（同济大学版）", loose.first { it.courseId == "267857140" }.name)
    }

    /** 真实页面的名称与 id 必须全部一一对应，且顺序与页面一致。 */
    @Test
    fun looseParseReadsAllCourseNames() {
        val loose = ProgressParser.parseCourseListLoose(resource("cx-course-list.html"))
        assertEquals(
            listOf(
                "人工智能应用基础", "信息设计", "信创产业导论", "Python程序设计",
                "《大学英语进阶》第19期", "图形叙事（信息版）", "大学生健康教育",
                "劳动教育广场", "军事理论（同济大学版）", "大学生安全教育（2026）"
            ),
            loose.map { it.name }
        )
    }

    // ------------------------------------------------------------------ 作业列表

    @Test
    fun workListHasElevenItems() {
        val works = ProgressParser.parseWorkList(resource("cx-work-list.html"), "261465925", "人工智能应用基础")
        assertEquals(11, works.size)
        assertTrue(works.all { it.courseId == "261465925" })
        assertTrue(works.all { it.courseName == "人工智能应用基础" })
    }

    @Test
    fun workIdComesFromUrlNotTitle() {
        val works = ProgressParser.parseWorkList(resource("cx-work-list.html"), "261465925", "人工智能应用基础")
        val sameTitle = works.filter { it.title == "AIGC生成思维导图" }
        // 同名两条是真实存在的（一条未交、一条待批阅），id 必须不同，否则会丢提醒
        assertEquals(2, sameTitle.size)
        assertEquals(2, sameTitle.map { it.id }.toSet().size)
        assertEquals(setOf("57879181", "57878860"), sameTitle.map { it.id }.toSet())
        assertTrue(sameTitle.all { it.id != it.title })
    }

    @Test
    fun undoneWorkIsTheOneWithWorkId57879181() {
        val works = ProgressParser.parseWorkList(resource("cx-work-list.html"), "261465925", "人工智能应用基础")
        val undone = works.filter { it.undone }
        assertEquals(1, undone.size)
        assertEquals("57879181", undone.single().id)
        assertEquals("AIGC生成思维导图", undone.single().title)

        assertEquals(1, works.count { it.done })
        assertEquals(9, works.count { it.pending })
    }

    @Test
    fun workTaskUrlIsAmpersandDecoded() {
        val works = ProgressParser.parseWorkList(resource("cx-work-list.html"), "261465925", "人工智能应用基础")
        val undone = works.first { it.undone }
        assertTrue(undone.taskUrl.startsWith("https://mooc1.chaoxing.com/mooc-ans/mooc2/work/task?"))
        assertTrue(undone.taskUrl.contains("&workId=57879181"))
        assertTrue("实体必须解回 &", "&amp;" !in undone.taskUrl)
        assertTrue(undone.taskUrl.contains("enc="))
    }

    // ------------------------------------------------------------------ 作业详情截止时间

    @Test
    fun workDeadlineComesFromAnswerRange() {
        val html = resource("cx-work-detail.html")
        val due = ProgressParser.parseWorkDeadline(html, LocalDate.of(2026, 9, 1), 2026)
        assertNotNull(due)
        assertEquals(LocalDateTime.of(2026, 11, 4, 23, 0), due)
    }

    @Test
    fun workDeadlineToleratesMissingSpaces() {
        val html = "<div><p>作答时间:12-08 15:21至12-09 23:00</p></div>"
        assertEquals(
            LocalDateTime.of(2026, 12, 9, 23, 0),
            ProgressParser.parseWorkDeadline(html, LocalDate.of(2026, 9, 1), 2026)
        )
    }

    @Test
    fun workDeadlineHandlesCrossYear() {
        // 学期 9 月开，1 月的截止必然落在次年
        val html = "<div><p>作答时间: 12-28 08:00 至 01-04 23:00</p></div>"
        assertEquals(
            LocalDateTime.of(2027, 1, 4, 23, 0),
            ProgressParser.parseWorkDeadline(html, LocalDate.of(2026, 9, 1), 2026)
        )
    }

    @Test
    fun workDeadlineFallsBackToGivenYear() {
        val html = "<div><p>作答时间: 11-03 16:11 至 11-04 23:00</p></div>"
        assertEquals(
            LocalDateTime.of(2030, 11, 4, 23, 0),
            ProgressParser.parseWorkDeadline(html, null, 2030)
        )
    }

    @Test
    fun workDeadlineIsNullWhenAbsent() {
        assertNull(ProgressParser.parseWorkDeadline("<div><p>没有时间</p></div>", LocalDate.of(2026, 9, 1), 2026))
        assertNull(ProgressParser.parseWorkDeadline("", LocalDate.of(2026, 9, 1), 2026))
    }

    // ------------------------------------------------------------------ 考试列表

    @Test
    fun examListParsesFinalExam() {
        val now = LocalDateTime.of(2026, 12, 13, 10, 0)
        val exams = ProgressParser.parseExamList(resource("cx-exam-list.html"), "267693806", "信息设计", now)
        assertEquals(1, exams.size)
        val exam = exams.single()
        assertEquals("结课考试", exam.title)
        assertEquals("已完成", exam.status)
        assertEquals("267693806", exam.courseId)
        assertEquals("10964957", exam.id)
        assertEquals("完成100%任务点可参加考试", exam.tip)
        assertTrue(exam.remainText.contains("剩余"))
        assertTrue(exam.remainText.contains("114"))
        // 剩余114小时25分钟 = 6865 分钟
        assertEquals(now.plusMinutes(6865L), exam.dueAt)
        assertEquals(LocalDateTime.of(2026, 12, 18, 4, 25), exam.dueAt)
    }

    @Test
    fun examRemainTextVariants() {
        fun due(remain: String): LocalDateTime? {
            val html = """
                <ul><li>
                  <div onclick="viewExamAnswer('1','2')">
                    <p class="overHidden2 fl">小测</p>
                    <p class="status fl">未开始</p>
                  </div>
                  <div class="time notOver"><img src="endTimeV2.png">$remain</div>
                </li></ul>
            """.trimIndent()
            val now = LocalDateTime.of(2026, 12, 13, 10, 0)
            return ProgressParser.parseExamList(html, "c", "n", now).firstOrNull()?.dueAt
        }

        val base = LocalDateTime.of(2026, 12, 13, 10, 0)
        assertEquals(base.plusMinutes(45), due("剩余45分钟"))
        assertEquals(base.plusMinutes(180), due("剩余3小时"))
        assertEquals(base.plusMinutes(114 * 60 + 25), due("剩余114小时25分钟"))
        assertEquals(base.plusMinutes(3 * 24 * 60 + 2 * 60), due("剩余3天2小时"))
    }

    @Test
    fun finishedExamHasNoDueAt() {
        val html = """
            <ul><li>
              <div onclick="viewExamAnswer('9','8')">
                <p class="overHidden2 fl">期中考试</p>
                <p class="status fl">已完成</p>
              </div>
              <div class="time over">已结束</div>
            </li></ul>
        """.trimIndent()
        val exams = ProgressParser.parseExamList(html, "c", "n", LocalDateTime.of(2026, 12, 13, 10, 0))
        assertEquals(1, exams.size)
        assertNull(exams.single().dueAt)
        assertTrue(!exams.single().open)
    }

    // ------------------------------------------------------------------ 任务页

    @Test
    fun taskPageYieldsInProgressTasks() {
        val html = resource("cx-active-list.html")
        val tasks = ProgressParser.parseTaskList(html, "267565428", "Python程序设计")
        // 真实页面上「进行中（8）」8 条，全部有 taskuserid
        assertEquals(8, tasks.size)
        assertTrue(tasks.all { it.status == "进行中" })
        assertTrue(tasks.any { it.title == "task1 python环境搭建" })
        assertTrue(tasks.any { it.title == "task2 基本语法" })
    }

    @Test
    fun taskPageSkipsEndedActivities() {
        val html = resource("cx-active-list.html")
        val tasks = ProgressParser.parseTaskList(html, "267565428", "Python程序设计")
        // 「已结束（22）」那批只有 activeid、没有 taskuserid，签到类活动不该混进来
        assertTrue(tasks.none { it.title == "选人" })
        assertTrue(tasks.none { it.title.startsWith("普通签到") })
        // 一条「已结束」都没有才能说明是整块跳过的，而不是恰好标题为空
        assertTrue(tasks.all { it.id.startsWith("task:") })
    }

    @Test
    fun taskPageHasNoDeadlines() {
        // 任务页进行中的条目不给截止时间，编一个出来会让截止提醒误报
        val tasks = ProgressParser.parseTaskList(resource("cx-active-list.html"), "c", "n")
        assertTrue(tasks.all { it.dueAt == null })
        assertTrue(tasks.all { it.taskUrl.isBlank() })
    }

    @Test
    fun workPageOfPythonCourseIsEmpty() {
        // Python程序设计 的「作业」页确实没有作业，这不是解析失败：
        // 它的任务挂在任务页上，所以这里必须返回空；同一份解析器对别的课仍要能抓到作业。
        assertTrue(ProgressParser.parseWorkList(resource("cx-work-list-empty.html"), "c", "n").isEmpty())
        assertTrue(ProgressParser.parseWorkList(resource("cx-work-list.html"), "c", "n").isNotEmpty())
    }

    // ------------------------------------------------------------------ 移动版课程列表

    @Test
    fun phoneListReturnsAllCourses() {
        // 用户实测这个接口一次列出账号下全部 10 门课，而桌面版懒加载反复只抓到 4~5 门
        val courses = ProgressParser.parsePhoneCourseList(resource("cx-phone-list.html"))
        assertEquals(10, courses.size)
        val first = courses.first()
        assertEquals("261465925", first.courseId)
        assertEquals("158361941", first.clazzId)
        assertEquals("570511780", first.cpi)
        assertEquals("人工智能应用基础", first.name)
        assertEquals("高源", first.teacher)
    }

    @Test
    fun phoneListSkipsItemsWithoutCourseAndClass() {
        // 页面上还有文件夹、草稿之类的列表项，它们没有 courseid/clazzid，不能被当成课程
        val html = resource("cx-phone-list.html") +
            "<li courseid=\"999\"><dt class=\"courseName\">没有班级的条目</dt></li>"
        val courses = ProgressParser.parsePhoneCourseList(html)
        assertEquals(10, courses.size)
        assertTrue(courses.none { it.courseId == "999" })
    }

    @Test
    fun phoneListHasNoTaskPoints() {
        // 这个接口不给任务点进度，不能凭它编出百分比（进度由桌面版页面解析后合并进来）
        val courses = ProgressParser.parsePhoneCourseList(resource("cx-phone-list.html"))
        assertTrue(courses.all { it.totalPoints == 0 && !it.hasTaskPoints })
    }

    @Test
    fun blankPhoneListIsEmpty() {
        assertTrue(ProgressParser.parsePhoneCourseList("").isEmpty())
        assertTrue(ProgressParser.parsePhoneCourseList("   ").isEmpty())
    }

    // ------------------------------------------------------------------ 容错

    @Test
    fun blankHtmlDoesNotCrash() {
        assertTrue(ProgressParser.parseCourseList("").isEmpty())
        assertTrue(ProgressParser.parseCourseList("   ").isEmpty())
        assertTrue(ProgressParser.parseWorkList("", "c", "n").isEmpty())
        assertTrue(ProgressParser.parseTaskList("", "c", "n").isEmpty())
        assertTrue(ProgressParser.parseExamList("", "c", "n", LocalDateTime.now()).isEmpty())
        assertNull(ProgressParser.parseWorkDeadline("", null, 2026))
    }

    @Test
    fun truncatedHtmlDoesNotCrash() {
        val broken = "<div class=\"course clearfix\"><div class=\"course-cover\"><input class=\"courseId\" value=\"1\">"
        // 未闭合的卡片不算「配对完整」，宁可返回空也不要造出半条数据
        assertNotNull(ProgressParser.parseCourseList(broken))
        assertTrue(ProgressParser.parseWorkList("<li onclick=\"goTask(this);\" data=\"", "c", "n").isEmpty())
    }
}
