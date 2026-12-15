package com.example.smartlife.reminder

import com.example.smartlife.model.AppData
import com.example.smartlife.model.CourseProgress
import com.example.smartlife.model.ExamItem
import com.example.smartlife.model.WorkItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * [computeDeadlineReminders] 的纯 JVM 单测。
 *
 * 这里最要紧的一条是 requestCode 不能撞：同一份作业会排「提前一天」和「提前两小时」
 * 两条闹钟，如果两条算出来是同一个 requestCode，PendingIntent 会互相覆盖，只剩一条能响。
 * 这个 bug 在实现里真出现过，所以单独立一条用例钉住。
 */
class DeadlineReminderTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    /** 2026-12-13 10:00 当作「现在」，方便直接算相对时间。 */
    private val now: LocalDateTime = LocalDateTime.of(2026, 12, 13, 10, 0)

    private fun work(
        id: String = "w1",
        title: String = "AIGC生成思维导图",
        courseName: String = "人工智能应用基础",
        status: String = "未交",
        dueAt: LocalDateTime? = now.plusDays(3)
    ) = WorkItem(
        id = id,
        courseId = "c1",
        courseName = courseName,
        title = title,
        status = status,
        dueAt = dueAt
    )

    private fun exam(
        id: String = "e1",
        title: String = "结课考试",
        status: String = "未开始",
        dueAt: LocalDateTime? = now.plusDays(3)
    ) = ExamItem(
        id = id,
        courseId = "c1",
        courseName = "信息设计",
        title = title,
        status = status,
        dueAt = dueAt
    )

    private fun data(works: List<WorkItem> = emptyList(), exams: List<ExamItem> = emptyList()) =
        AppData(
            progress = listOf(
                CourseProgress(
                    courseId = "c1",
                    name = "人工智能应用基础",
                    donePoints = 34,
                    totalPoints = 34,
                    works = works,
                    exams = exams
                )
            )
        )

    @Test
    fun undoneWorkProducesTwoReminders() {
        val out = computeDeadlineReminders(data(works = listOf(work())), now, zone = zone)
        // 提前一天 + 提前两小时
        assertEquals(2, out.size)
        assertEquals(listOf(24 * 60, 2 * 60), out.map { it.leadMinutes }.sortedDescending())
    }

    @Test
    fun twoRemindersOfSameItemGetDifferentRequestCodes() {
        val out = computeDeadlineReminders(data(works = listOf(work())), now, zone = zone)
        assertEquals(2, out.size)
        val codes = out.map { ReminderIds.ofDeadline(it.requestKey) }
        assertEquals(2, codes.distinct().size)
        assertNotEquals(codes[0], codes[1])
    }

    @Test
    fun differentItemsNeverShareRequestCode() {
        val out = computeDeadlineReminders(
            data(works = listOf(work(id = "w1"), work(id = "w2"))),
            now,
            zone = zone
        )
        val codes = out.map { ReminderIds.ofDeadline(it.requestKey) }
        assertEquals(codes.size, codes.distinct().size)
    }

    @Test
    fun handInWorkIsNotReminded() {
        // 已交掉的作业即使还挂着未来截止时间，也不该再打扰用户
        val out = computeDeadlineReminders(
            data(works = listOf(work(status = "已完成"))),
            now,
            zone = zone
        )
        assertTrue(out.isEmpty())
    }

    @Test
    fun pendingWorkIsNotReminded() {
        // 待批阅 = 已经交了，只是老师还没批
        val out = computeDeadlineReminders(
            data(works = listOf(work(status = "待批阅"))),
            now,
            zone = zone
        )
        assertTrue(out.isEmpty())
    }

    @Test
    fun workWithoutDueDateIsSkipped() {
        // 学习通列表页本身不带截止时间，抓不到详情就没有 dueAt，这种不能猜
        val out = computeDeadlineReminders(data(works = listOf(work(dueAt = null))), now, zone = zone)
        assertTrue(out.isEmpty())
    }

    @Test
    fun alreadyOverdueIsSkipped() {
        val out = computeDeadlineReminders(
            data(works = listOf(work(dueAt = now.minusHours(1)))),
            now,
            zone = zone
        )
        assertTrue(out.isEmpty())
    }

    @Test
    fun openExamIsReminded() {
        val out = computeDeadlineReminders(data(exams = listOf(exam())), now, zone = zone)
        assertEquals(2, out.size)
        assertTrue(out.all { it.key.startsWith("exam:") })
        assertTrue(out.all { it.title == "考试快截止了" })
    }

    @Test
    fun finishedExamIsNotReminded() {
        val out = computeDeadlineReminders(
            data(exams = listOf(exam(status = "已完成"))),
            now,
            zone = zone
        )
        assertTrue(out.isEmpty())
    }

    @Test
    fun workAndExamKeysDoNotCollide() {
        // 作业和考试都用数字 id 命名时，前缀必须把它俩分开
        val out = computeDeadlineReminders(
            data(works = listOf(work(id = "100")), exams = listOf(exam(id = "100"))),
            now,
            zone = zone
        )
        val codes = out.map { ReminderIds.ofDeadline(it.requestKey) }
        assertEquals(codes.size, codes.distinct().size)
    }

    @Test
    fun deadlineBeyondHorizonIsSkipped() {
        // 默认视界 7 天，40 天后的考试不该现在占闹钟
        val out = computeDeadlineReminders(
            data(exams = listOf(exam(dueAt = now.plusDays(40)))),
            now,
            zone = zone
        )
        assertTrue(out.isEmpty())
    }

    @Test
    fun sameDayDeadlineOnlyKeepsTwoHourReminder() {
        // 还有 5 小时截止：提前一天那条已经过点了，只剩提前两小时
        val out = computeDeadlineReminders(
            data(works = listOf(work(dueAt = now.plusHours(5)))),
            now,
            zone = zone
        )
        assertEquals(1, out.size)
        assertEquals(2 * 60, out.single().leadMinutes)
    }

    @Test
    fun resultsAreSortedByTriggerTime() {
        val out = computeDeadlineReminders(
            data(
                works = listOf(work(id = "w1", dueAt = now.plusDays(5))),
                exams = listOf(exam(id = "e1", dueAt = now.plusDays(2)))
            ),
            now,
            zone = zone
        )
        val times = out.map { it.triggerAtMillis }
        assertEquals(times.sorted(), times)
    }

    @Test
    fun hardCapKeepsAlarmBudgetBounded() {
        // 20 条上限：25 份作业能把 50 个候选裁到 20 个
        val many = (1..25).map { work(id = "w$it", dueAt = now.plusDays(1).plusHours(it.toLong())) }
        val out = computeDeadlineReminders(data(works = many), now, zone = zone)
        assertTrue(out.size <= 20)
    }

    @Test
    fun bodyCarriesCourseAndDueText() {
        val out = computeDeadlineReminders(data(works = listOf(work())), now, zone = zone)
        val body = out.first().body
        assertTrue(body.contains("人工智能应用基础"))
        assertTrue(body.contains("AIGC生成思维导图"))
        assertTrue(body.contains("截止"))
    }
}
