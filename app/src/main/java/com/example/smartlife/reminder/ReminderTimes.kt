package com.example.smartlife.reminder

import com.example.smartlife.model.AppData
import com.example.smartlife.model.Occurrence
import com.example.smartlife.model.TodoTask
import com.example.smartlife.schedule.ScheduleCalculator
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 提醒视野上限：最多排 30 天内的提醒。
 *
 * 注意实际视野还会被 [ScheduleCalculator.SEARCH_DAYS]（21 天）截断——这里只是上限保护，
 * 防止某些极端数据（例如 weeks 全部命中）把闹钟数量堆到不可控。
 */
internal const val REMINDER_HORIZON_DAYS = 30

/** 截止时间在通知里怎么写：跨月跨天都必须一眼看清，所以带月日与时间。 */
private val DEADLINE_DUE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日 HH:mm")

/** 一次批量重排最多排多少个闹钟，和 [ScheduleCalculator.upcoming] 的 limit 一致。 */
private const val MAX_REMINDERS = 30

/**
 * 纯函数：算出接下来应该排哪些闹钟。
 *
 * 不依赖任何 Android API（[zone] 显式传入），因此同样的输入在任何环境下结果一致，
 * 边界逻辑可以直接用脚本/单测验证。
 *
 * @return 触发时间戳（毫秒，UTC）到对应上课Occurrence 的列表，按触发时间升序。
 *
 * 规则：
 * - `reminder.enabled == false` 时返回空列表（调用方通常直接走 cancelAll）。
 * - 只排 `remindAt` 严格晚于 [now] 的：已经过去的提醒不补发，避免 App 启动瞬间弹一堆过期通知。
 * - 只排 `remindAt` 不晚于 `now + horizonDays` 的。
 * - 提前量按课程取 [com.example.smartlife.model.ReminderSettings.leadFor]。
 */
internal fun computeReminderTimes(
    data: AppData,
    now: LocalDateTime,
    horizonDays: Int = REMINDER_HORIZON_DAYS,
    zone: ZoneId = ZoneId.systemDefault()
): List<Pair<Long, Occurrence>> {
    if (!data.reminder.enabled) return emptyList()

    val deadline = now.plusDays(horizonDays.toLong())
    return ScheduleCalculator.upcoming(data, now, limit = MAX_REMINDERS)
        .mapNotNull { occurrence ->
            val leadMinutes = data.reminder.leadFor(occurrence.session.courseId)
            val remindAt = occurrence.remindAt(leadMinutes)
            if (!remindAt.isAfter(now) || remindAt.isAfter(deadline)) return@mapNotNull null
            remindAt.atZone(zone).toInstant().toEpochMilli() to occurrence
        }
        .sortedBy { it.first }
}

/**
 * 闹钟 requestCode / 通知 id 的唯一算法。
 *
 * 用 sessionKey + 日期做稳定 hash：同一节课的每次发生都不同，重复排同一个提醒时
 * requestCode 不变，FLAG_UPDATE_CURRENT 就能原地覆盖而不是堆积重复闹钟。
 */
internal object ReminderIds {

    fun of(occurrence: Occurrence): Int = of(occurrence.session.key, occurrence.date.toString())

    fun of(sessionKey: String, dateIso: String): Int = (sessionKey + dateIso).hashCode()

    /** 待办提醒的 requestCode。加前缀是为了和上课提醒隔开，两者不会互相覆盖。 */
    fun ofTodo(todoId: String): Int = ("todo:" + todoId).hashCode()

    /**
     * 作业/考试截止提醒的 requestCode。
     * 前缀再加一层：「同一门课的同一条作业」和「同一门课的同一条待办」不能撞 id。
     */
    /**
     * 截止提醒的 requestCode。
     *
     * [requestKey] 形如 `work:57879181@1440`，已含提前量，同一截止项的两次提醒不会互相覆盖。
     */
    fun ofDeadline(requestKey: String): Int = ("deadline:$requestKey").hashCode()
}

/** 待办提醒相对上课提醒少得多，给一个独立的上限，免得几十条待办把上课提醒挤掉。 */
private const val MAX_TODO_REMINDERS = 20

/**
 * 一条作业/考试截止提醒。
 *
 * @param key 稳定标识（`work:<id>` / `exam:<id>`），同一项的两条提醒共用它
 * @param leadMinutes 提前量（分钟）。**必须参与 requestCode**：同一个截止项会排
 *   「提前一天」和「提前两小时」两条闹钟，只用 key 当 requestCode 的话后一条会把前一条覆盖掉，
 *   结果只剩一条能响。
 * @param title 通知标题，例如「作业快截止了」
 * @param body 通知正文，例如「人工智能应用基础 · AIGC生成思维导图 / 11月4日 23:00 截止」
 */
internal data class DeadlineReminder(
    val key: String,
    val leadMinutes: Int,
    val triggerAtMillis: Long,
    val title: String,
    val body: String,
    val dueAt: LocalDateTime
) {
    /** 算 requestCode 用的唯一键：同一项的两次提醒必须不同。 */
    val requestKey: String get() = "$key@$leadMinutes"
}

/**
 * 截止提醒的提前量（分钟）：提前一天 + 提前两小时各提醒一次。
 *
 * 只提醒一次不够用 —— 提前一天那一次容易被忽略，只提两小时又来不及做；
 * 两次的成本很低（每条截止最多 2 个闹钟），却覆盖了「早点知道」和「马上要做」。
 */
private val DEADLINE_LEADS = listOf(24 * 60, 2 * 60)

/** 一次最多排多少条截止提醒，防止几十门课一起把闹钟预算吃光。 */
private const val MAX_DEADLINE_REMINDERS = 20

/**
 * 纯函数：算出接下来要排哪些作业/考试截止提醒。
 *
 * 只看「未交作业」和「未完成考试」。已经交掉/考完的项即使还留着截止时间也不该再提醒。
 * 与待办提醒同理，不吃「上课提醒」那个全局开关（用户可能只想关上课铃）。
 *
 * @return 按触发时间升序，同一时刻的先后按 key 排（保证结果稳定）。
 */
internal fun computeDeadlineReminders(
    data: AppData,
    now: LocalDateTime,
    horizonDays: Int = REMINDER_HORIZON_DAYS,
    zone: ZoneId = ZoneId.systemDefault()
): List<DeadlineReminder> {
    val horizon = now.plusDays(horizonDays.toLong())
    val works = data.progress.asSequence()
        .flatMap { it.works.asSequence() }
        .filter { it.undone }
        .mapNotNull { w ->
            val due = w.dueAt ?: return@mapNotNull null
            Triple("work:" + w.id, w.courseName, w.title) to due
        }
    val exams = data.progress.asSequence()
        .flatMap { it.exams.asSequence() }
        .filter { !it.done }
        .mapNotNull { e ->
            val due = e.dueAt ?: return@mapNotNull null
            Triple("exam:" + e.id, e.courseName, e.title) to due
        }

    val out = mutableListOf<DeadlineReminder>()
    for ((info, due) in works + exams) {
        if (!due.isAfter(now)) continue
        val (key, courseName, itemTitle) = info
        val label = if (key.startsWith("exam:")) "考试" else "作业"
        val where = listOf(courseName, itemTitle).filter { it.isNotBlank() }.joinToString(" · ")
        val dueText = due.format(DEADLINE_DUE_FORMAT)
        DEADLINE_LEADS.forEach { lead ->
            val remindAt = due.minusMinutes(lead.toLong())
            if (!remindAt.isAfter(now) || remindAt.isAfter(horizon)) return@forEach
            val whenText = if (lead >= 24 * 60) "明天这个时候就截止了" else "还有 ${lead / 60} 小时就截止了"
            out += DeadlineReminder(
                key = key,
                leadMinutes = lead,
                triggerAtMillis = remindAt.atZone(zone).toInstant().toEpochMilli(),
                title = "${label}快截止了",
                body = if (where.isBlank()) "$dueText 截止" else "$where / $dueText 截止（$whenText）",
                dueAt = due
            )
        }
    }
    return out.sortedWith(compareBy({ it.triggerAtMillis }, { it.key })).take(MAX_DEADLINE_REMINDERS)
}


/**
 * 纯函数：算出接下来要排哪些待办提醒。
 *
 * 与 [computeReminderTimes] 分开的理由：待办不依赖课表（没有 [AppData.sessions] 也能提醒），
 * 也不该吃「上课提醒」那个全局开关——用户可能只想关掉上课提醒、保留自己的备忘。
 * 因此这里只看每条待办自己的时间与提前量，不看 [com.example.smartlife.model.ReminderSettings.enabled]。
 *
 * @return 触发时间戳（毫秒，UTC）到对应待办的列表，按触发时间升序。
 */
internal fun computeTodoReminderTimes(
    data: AppData,
    now: LocalDateTime,
    horizonDays: Int = REMINDER_HORIZON_DAYS,
    zone: ZoneId = ZoneId.systemDefault()
): List<Pair<Long, TodoTask>> {
    val deadline = now.plusDays(horizonDays.toLong())
    return data.todos
        .asSequence()
        .filter { it.willRemind }
        .mapNotNull { todo ->
            val due = todo.dueAt ?: return@mapNotNull null
            val remindAt = due.minusMinutes(todo.remindMinutesBefore.toLong())
            // 已经过去的提醒不补发，否则 App 一启动就会弹出一堆过期通知。
            if (!remindAt.isAfter(now) || remindAt.isAfter(deadline)) return@mapNotNull null
            remindAt.atZone(zone).toInstant().toEpochMilli() to todo
        }
        .sortedBy { it.first }
        .take(MAX_TODO_REMINDERS)
        .toList()
}

