package com.example.smartlife.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.example.smartlife.MainActivity
import com.example.smartlife.model.AppData
import com.example.smartlife.model.Occurrence
import com.example.smartlife.model.TodoTask
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 上课提醒的排程器：负责把 AppData 里的课程换算成系统闹钟。
 *
 * 设计要点：
 * - 所有闹钟都用「sessionKey + 日期」的稳定 hash 当 requestCode，重复排同一条提醒时
 *   会原地覆盖（FLAG_UPDATE_CURRENT），不会堆出重复闹钟。
 * - 已排的 id 落盘到 SharedPreferences，[cancelAll] 靠它把系统里的闹钟逐个撤掉；
 *   进程被杀后这份记录仍然有效（闹钟本身也由系统跨进程持有）。
 * - 视图窗口上限 [REMINDER_HORIZON_DAYS] 天，避免一次性排出几百个闹钟（系统对每应用有数量上限）。
 */
class ReminderScheduler private constructor(context: Context) {

    private val appContext: Context = context.applicationContext

    private val alarmManager: AlarmManager? =
        appContext.getSystemService(AlarmManager::class.java)

    /** 只存「已排闹钟的 id 列表」，内容很小，写入开销可以忽略。 */
    private val prefs = appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    /**
     * 重排全部提醒。先整体撤销旧闹钟，再按当前数据重新排。
     * 先撤销是必要的：课表同步后可能有课程被删/改时间，残留闹钟会在错误时间响。
     *
     * 关于精确闹钟权限被撤销时的行为（Android 17 / API 37 模拟器实测，非推断）：
     * - 撤销 SCHEDULE_EXACT_ALARM 后，系统会主动取消该应用**已经排好的**精确闹钟，
     *   `dumpsys alarm` 的 Removal history 里能看到 `Reason=exact_alarm_permission_revoked`
     *   和我自己的闹钟 tag；撤销后那些闹钟确实不会再响。
     *   也就是说「撤销 → 系统清闹钟 → 用户收不到提醒」这条链是真实存在的，
     *   本类无法阻止，只能靠重新授权后重排来恢复（见 [BootReceiver]）。
     * - 授予权限时会收到 ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED，
     *   撤销时**不会**收到任何广播，所以撤销后只能等下一次 App 启动/开机/改时间才会重排。
     * - 因此这里的降级路径只覆盖「权限检查与 setExact 之间被撤销」这种竞态，
     *   被系统事后清理的闹钟不在本函数的兜底范围内。
     */
    @Synchronized
    fun rescheduleAll(data: AppData, now: LocalDateTime = LocalDateTime.now()) {
        cancelAllLocked()

        // 渠道要在设置声音/震动之后、发通知之前就存在，否则第一条提醒可能没有声音。
        ensureChannel()

        if (!data.reminder.enabled) {
            Log.i(TAG, "上课提醒开关已关闭，只清理上课闹钟（待办提醒与截止提醒不受这个开关影响）")
        } else {
            scheduleClassReminders(data, now)
        }
        scheduleTodoReminders(data, now)
        scheduleDeadlineReminders(data, now)
    }

    private fun scheduleClassReminders(data: AppData, now: LocalDateTime) {
        val planned = computeReminderTimes(data, now)
        if (planned.isEmpty()) {
            Log.i(TAG, "没有需要排的上课提醒（无未来课程或提醒时间已过）")
            return
        }

        // exact 只表示「排程时的期望」。真实结果以每条 armAlarm 的返回为准：
        // 精确分支可能抛 SecurityException 后自己降级，用期望值统计会掩盖降级事实。
        val wantExact = canScheduleExactAlarms()
        var exactArmed = 0
        var inexactArmed = 0
        planned.forEach { (triggerAtMillis, occurrence) ->
            val result = armAlarm(triggerAtMillis, occurrence, data, wantExact)
            if (result.armed) {
                if (result.exact) exactArmed++ else inexactArmed++
            }
        }
        val armed = exactArmed + inexactArmed
        if (armed < planned.size) {
            // 排失败通常是精确闹钟权限被撤或 ROM 拦截；必须留痕，否则用户只会觉得「不提醒了」而无从排查。
            Log.e(
                TAG,
                "重排未全部成功：计划 ${planned.size} 个，成功 $armed 个" +
                    "（精确 $exactArmed 个，降级 $inexactArmed 个），期望精确模式=$wantExact"
            )
        } else if (inexactArmed > 0) {
            // 全部排上了但有降级：这是「能响但不准」的状态，值得一条 warn 而不是 info。
            Log.w(
                TAG,
                "重排完成但已降级：计划 ${planned.size} 个，成功 $armed 个" +
                    "（精确 $exactArmed 个，降级 $inexactArmed 个），期望精确模式=$wantExact"
            )
        } else {
            Log.i(
                TAG,
                "重排完成：计划 ${planned.size} 个，成功 $armed 个（精确 $exactArmed 个），" +
                    "期望精确模式=$wantExact"
            )
        }
    }

    /**
     * 排用户自己建的待办提醒。
     *
     * 刻意不看 [com.example.smartlife.model.ReminderSettings.enabled]：
     * 那个开关管的是「上课提醒」，而待办是用户自己写的备忘，
     * 关掉上课提醒不代表他不想被自己的待办叫醒。
     */
    private fun scheduleTodoReminders(data: AppData, now: LocalDateTime) {
        val planned = computeTodoReminderTimes(data, now)
        if (planned.isEmpty()) return
        val wantExact = canScheduleExactAlarms()
        val armed = planned.count { (triggerAtMillis, todo) -> armTodoAlarm(triggerAtMillis, todo, wantExact) }
        if (armed < planned.size) {
            Log.e(TAG, "待办提醒未全部成功：计划 ${planned.size} 个，成功 $armed 个")
        } else {
            Log.i(TAG, "待办提醒重排完成：计划 ${planned.size} 个，成功 $armed 个")
        }
    }


    /**
     * 排作业 / 考试的截止提醒。
     *
     * 与上课/待办提醒同构，单独一份的理由是它的数据来源是「学习通同步回来的进度」，
     * 用户手上没有任何一份是它自己的配置，所以既不看 reminder.enabled，也不看 perCourse 提前量。
     */
    private fun scheduleDeadlineReminders(data: AppData, now: LocalDateTime) {
        val planned = computeDeadlineReminders(data, now)
        if (planned.isEmpty()) return
        val wantExact = canScheduleExactAlarms()
        val armed = planned.count { armDeadlineAlarm(it, wantExact) }
        if (armed < planned.size) {
            Log.e(TAG, "截止提醒未全部成功：计划 ${planned.size} 个，成功 $armed 个")
        } else {
            Log.i(TAG, "截止提醒重排完成：计划 ${planned.size} 个，成功 $armed 个")
        }
    }


    /**
     * 排一条截止提醒。与 [armTodoAlarm] 同构，单独一份是因为 extra 字段完全不同：
     * 截止项只有「标题 + 正文 + 截止时刻」，没有备注、没有课程归属。
     *
     * @return 是否成功交给 AlarmManager（精确失败时降级成功仍算 true）
     */
    private fun armDeadlineAlarm(reminder: DeadlineReminder, wantExact: Boolean): Boolean {
        // requestCode 必须带上提前量：同一个截止项有「提前一天」「提前两小时」两条闹钟，
        // 只用 key 的话后一条会用同一个 PendingIntent 把前一条覆盖掉。
        val id = ReminderIds.ofDeadline(reminder.requestKey)
        val result = armStrong(
            triggerAtMillis = reminder.triggerAtMillis,
            wantExact = wantExact,
            label = reminder.title,
            pendingIntent = { exact -> deadlineFirePendingIntent(id, reminder, exact) }
        )
        if (result.armed) rememberId(KEY_SCHEDULED_DEADLINE_IDS, id)
        return result.armed
    }

    private fun deadlineFirePendingIntent(
        id: Int,
        reminder: DeadlineReminder,
        exact: Boolean
    ): PendingIntent {
        val intent = deadlineReceiverIntent().apply {
            putExtra(DeadlineReminderReceiver.EXTRA_DEADLINE_TITLE, reminder.title)
            putExtra(DeadlineReminderReceiver.EXTRA_DEADLINE_BODY, reminder.body)
            putExtra(
                DeadlineReminderReceiver.EXTRA_DEADLINE_DUE_AT,
                reminder.dueAt.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            )
            putExtra(DeadlineReminderReceiver.EXTRA_DEADLINE_NOTIFICATION_ID, id)
            putExtra(DeadlineReminderReceiver.EXTRA_DEADLINE_ALARM_EXACT, exact)
        }
        return PendingIntent.getBroadcast(
            appContext,
            id,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    /**
     * 只补排最近的一条提醒。
     * 用在 App 回到前台这类「快速补排」场景：不做全量重排，避免主线程上做多余工作。
     */
    @Synchronized
    fun scheduleNext(data: AppData, now: LocalDateTime = LocalDateTime.now()) {
        if (!data.reminder.enabled) return
        val next = computeReminderTimes(data, now).firstOrNull() ?: return
        ensureChannel()
        armAlarm(next.first, next.second, data, canScheduleExactAlarms())
    }

    /** 撤销全部已排提醒，退出登录/清空数据时调用。 */
    @Synchronized
    fun cancelAll() {
        cancelAllLocked()
    }

    /** 幂等创建通知渠道；App 启动时调用一次，重复调用无副作用。 */
    fun ensureChannel() {
        ReminderChannels.ensureChannels(appContext)
    }

    // ---------------------------------------------------------------- 内部实现

    private fun cancelAllLocked() {
        cancelIds(KEY_SCHEDULED_IDS, classReceiverIntent())
        cancelIds(KEY_SCHEDULED_TODO_IDS, todoReceiverIntent())
        cancelIds(KEY_SCHEDULED_DEADLINE_IDS, deadlineReceiverIntent())
    }

    /**
     * 按落盘的 id 逐个找回并撤销闹钟。
     *
     * 上课提醒和待办提醒用两个不同的 action（因此是不同的 PendingIntent），
     * 撤销时必须用各自对应的那个 Intent 才能匹配上，所以 action 要作为参数传进来。
     */
    private fun cancelIds(key: String, baseIntent: Intent) {
        val ids = prefs.getStringSet(key, null).orEmpty()
        if (ids.isNotEmpty()) {
            ids.forEach { raw ->
                val id = raw.toIntOrNull() ?: return@forEach
                // FLAG_NO_CREATE：只找回已存在的 PendingIntent，不为已经不存在的闹钟凭空创建。
                val pendingIntent = PendingIntent.getBroadcast(
                    appContext,
                    id,
                    baseIntent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE
                )
                if (pendingIntent != null) {
                    alarmManager?.cancel(pendingIntent)
                    // 顺手把 PendingIntent 本身也撤掉，防止它继续占着系统里的槽位。
                    pendingIntent.cancel()
                }
            }
        }
        prefs.edit().remove(key).apply()
    }


    /**
     * 真正调用 AlarmManager。精确闹钟被系统拒绝（权限在检查与设置之间被撤销、
     * 或者 ROM 定制的限制）时降级为不精确闹钟，并让通知文案不承诺精确时间。
     *
     * 精确分支用 [AlarmManager.setAlarmClock] 而不是 [AlarmManager.setExactAndAllowWhileIdle]：
     * 真机上出现过「App 不在后台就不响、点开 App 才补发通知」——这是国产 ROM / 省电策略
     * 把普通精确闹钟压到进程启动时才投递的典型表现。`setAlarmClock` 是系统里优先级最高的
     * 闹钟类型（会在状态栏显示闹钟图标），它不受 Doze 与后台限制推迟，代价是必须提供
     * 一个「点闹钟图标去哪」的 Intent。
     *
     * 注意 [EXTRA_ALARM_EXACT][ReminderReceiver.EXTRA_ALARM_EXACT] 必须写「实际」排上的模式：
     * 降级分支会用 [PendingIntent.FLAG_UPDATE_CURRENT] 重建一个 extra=false 的
     * PendingIntent，覆盖掉精确分支里已经固化进 extras 的那一份。
     */
    private fun armAlarm(
        triggerAtMillis: Long,
        occurrence: Occurrence,
        data: AppData,
        wantExact: Boolean
    ): ArmResult {
        val id = ReminderIds.of(occurrence)
        val result = armStrong(
            triggerAtMillis = triggerAtMillis,
            wantExact = wantExact,
            label = occurrence.courseName,
            pendingIntent = { exact -> firePendingIntent(id, occurrence, data, exact) }
        )
        if (result.armed) rememberId(KEY_SCHEDULED_IDS, id)
        return result
    }

    /**
     * 排一条待办提醒。与 [armAlarm] 同构，单独一份的理由是：
     * 待办只有 title/dueAt，没有课程名、地点、节次这些字段，
     * 塞进上课提醒那套 extra 里会留下一堆空值，通知文案也会串味。
     *
     * @return 是否成功交给 AlarmManager（精确失败时降级成功仍算 true）
     */
    private fun armTodoAlarm(triggerAtMillis: Long, todo: TodoTask, wantExact: Boolean): Boolean {
        val id = ReminderIds.ofTodo(todo.id)
        val result = armStrong(
            triggerAtMillis = triggerAtMillis,
            wantExact = wantExact,
            label = todo.title,
            pendingIntent = { exact -> todoFirePendingIntent(id, todo, exact) }
        )
        if (result.armed) rememberId(KEY_SCHEDULED_TODO_IDS, id)
        return result.armed
    }

    /**
     * 三种提醒共用的排程入口：优先用系统最高优先级闹钟，失败再逐级降级。
     *
     * 为什么统一走 `setAlarmClock`：真机报告「App 不在后台时不发通知，点开 App 才发」，
     * 这是 ROM 把 `setExactAndAllowWhileIdle` 的投递压到进程启动时的典型表现。
     * `setAlarmClock` 在系统里等同「用户设的闹钟」，Doze 与后台限制都不会推迟它。
     *
     * 降级顺序：[AlarmManager.setAlarmClock] → [AlarmManager.setExactAndAllowWhileIdle]
     * → [AlarmManager.setAndAllowWhileIdle]。每一级都记日志，真机出问题时能看出停在哪级。
     *
     * @param pendingIntent 按「是否精确」构造 Intent：降级时必须换成 extra=false 的那一份，
     *   否则通知文案仍会承诺精确时间。
     * @return 排程结果；[ArmResult.exact] 反映**实际**排上的模式（降级时为 false）
     */
    private fun armStrong(
        triggerAtMillis: Long,
        wantExact: Boolean,
        label: String,
        pendingIntent: (exact: Boolean) -> PendingIntent
    ): ArmResult {
        val scheduler = alarmManager ?: run {
            Log.w(TAG, "AlarmManager 不可用，跳过排程：$label")
            return ArmResult(armed = false, exact = false)
        }
        if (wantExact) {
            try {
                scheduler.setAlarmClock(
                    AlarmManager.AlarmClockInfo(triggerAtMillis, showAppIntent()),
                    pendingIntent(true)
                )
                return ArmResult(armed = true, exact = true)
            } catch (e: SecurityException) {
                Log.w(TAG, "闹钟被系统拒绝（权限），降级：$label", e)
            } catch (e: RuntimeException) {
                Log.w(TAG, "setAlarmClock 失败，降级：$label", e)
            }
            // 先退到普通精确闹钟：它比不精确的准时，只是可能被省电策略推迟。
            val exactOk = runCatching {
                scheduler.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent(true)
                )
            }.isSuccess
            if (exactOk) return ArmResult(armed = true, exact = true)
        }
        return try {
            // 同一 requestCode + FLAG_UPDATE_CURRENT，会替换掉上面那份 extra=true 的 PendingIntent。
            scheduler.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAtMillis,
                pendingIntent(false)
            )
            ArmResult(armed = true, exact = false)
        } catch (e: RuntimeException) {
            Log.e(TAG, "排闹钟失败：$label @ $triggerAtMillis", e)
            ArmResult(armed = false, exact = false)
        }
    }

    private fun todoFirePendingIntent(id: Int, todo: TodoTask, exact: Boolean): PendingIntent {
        val zone = ZoneId.systemDefault()
        val intent = todoReceiverIntent().apply {
            putExtra(TodoReminderReceiver.EXTRA_TODO_TITLE, todo.title)
            putExtra(TodoReminderReceiver.EXTRA_TODO_NOTE, todo.note)
            putExtra(TodoReminderReceiver.EXTRA_TODO_COURSE, todo.courseName)
            // 到期时刻用毫秒传：接收端要按「触发时刻」反算还剩多久，不能信任排程时的提前量。
            todo.dueAt?.let {
                putExtra(TodoReminderReceiver.EXTRA_TODO_DUE_AT, it.atZone(zone).toInstant().toEpochMilli())
                putExtra(TodoReminderReceiver.EXTRA_TODO_DUE_TEXT, it.format(TODO_DUE_FORMAT))
            }
            putExtra(TodoReminderReceiver.EXTRA_TODO_NOTIFICATION_ID, id)
            putExtra(TodoReminderReceiver.EXTRA_TODO_ALARM_EXACT, exact)
        }
        return PendingIntent.getBroadcast(
            appContext,
            id,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    /**
     * 一次排程的真实结果。
     *
     * @param armed 是否成功交给 AlarmManager
     * @param exact 是否真的以精确模式排上（false 表示降级或失败）
     */
    private data class ArmResult(val armed: Boolean, val exact: Boolean)

    private fun firePendingIntent(
        id: Int,
        occurrence: Occurrence,
        data: AppData,
        exact: Boolean
    ): PendingIntent {
        val zone = ZoneId.systemDefault()
        val intent = classReceiverIntent().apply {
            putExtra(ReminderReceiver.EXTRA_COURSE_NAME, occurrence.session.courseName)
            putExtra(ReminderReceiver.EXTRA_LOCATION, occurrence.session.location)
            // 有校区就带上：通知里说「在 教学楼505 上课」而没写哪个校区，
            // 多校区学校里等于没说。
            occurrence.session.campus?.takeIf { it.isNotBlank() }?.let {
                putExtra(ReminderReceiver.EXTRA_CAMPUS, it)
            }
            putExtra(ReminderReceiver.EXTRA_START_TIME, occurrence.start.format(HH_MM))
            putExtra(ReminderReceiver.EXTRA_END_TIME, occurrence.end.format(HH_MM))
            putExtra(
                ReminderReceiver.EXTRA_START_EPOCH_MILLIS,
                occurrence.start.atZone(zone).toInstant().toEpochMilli()
            )
            putExtra(
                ReminderReceiver.EXTRA_LEAD_MINUTES,
                // 用 courseId 取提前量，和设置页保持一致（含按课程覆盖）。
                data.reminder.leadFor(occurrence.session.courseId)
            )
            putExtra(ReminderReceiver.EXTRA_NOTIFICATION_ID, id)
            putExtra(ReminderReceiver.EXTRA_ALARM_EXACT, exact)
        }
        return PendingIntent.getBroadcast(
            appContext,
            id,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    /** 撤销时使用的 Intent：只保留组件和 action，足以匹配同一个 PendingIntent。 */
    private fun classReceiverIntent(): Intent =
        Intent(appContext, ReminderReceiver::class.java)
            .setAction(ReminderReceiver.ACTION_CLASS_REMINDER)

    private fun todoReceiverIntent(): Intent =
        Intent(appContext, TodoReminderReceiver::class.java)
            .setAction(TodoReminderReceiver.ACTION_TODO_REMINDER)

    private fun deadlineReceiverIntent(): Intent =
        Intent(appContext, DeadlineReminderReceiver::class.java)
            .setAction(DeadlineReminderReceiver.ACTION_DEADLINE_REMINDER)

    /**
     * `setAlarmClock` 要求的「点状态栏闹钟图标去哪」。
     *
     * 它和「响铃后发通知」是两件事：这里只负责用户主动点闹钟图标时打开 App，
     * 真正的通知由 receiver 发。用 SINGLE_TOP 避免把已经在后台的界面重开一份。
     */
    private fun showAppIntent(): PendingIntent {
        val intent = Intent(appContext, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addCategory(Intent.CATEGORY_LAUNCHER)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            appContext,
            SHOW_APP_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    /**
     * API 31 起精确闹钟需要用户在系统设置里授权（SCHEDULE_EXACT_ALARM）。
     * API 29/30 没有这个概念，直接视为可用。
     */
    private fun canScheduleExactAlarms(): Boolean {
        val scheduler = alarmManager ?: return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return scheduler.canScheduleExactAlarms()
    }

    /**
     * 记下已排的 requestCode，供 [cancelIds] 逐个撤销。
     *
     * 上课提醒和待办提醒分开存两份：两者的 requestCode 是同一套 int 空间，
     * 混在一个集合里会导致撤销时用错 action 匹配不上。
     */
    private fun rememberId(key: String, id: Int) {
        val current = prefs.getStringSet(key, emptySet()).orEmpty().toMutableSet()
        if (current.add(id.toString())) {
            // 改的是副本，必须整份写回：SharedPreferences 的 StringSet 不允许原地修改。
            prefs.edit().putStringSet(key, current).apply()
        }
    }

    companion object {
        private const val TAG = "ReminderScheduler"
        private const val PREF_NAME = "smart_life_reminders"
        private const val KEY_SCHEDULED_IDS = "scheduled_ids"
        private const val KEY_SCHEDULED_TODO_IDS = "scheduled_todo_ids"
        private const val KEY_SCHEDULED_DEADLINE_IDS = "scheduled_deadline_ids"

        /** `setAlarmClock` 的展示 Intent 用一个固定 requestCode，全 App 共用一份即可。 */
        private const val SHOW_APP_REQUEST_CODE = 1024

        private val HH_MM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

        /** 待办到期的展示格式：跨天提醒要能看出是哪天，所以带上月日。 */
        private val TODO_DUE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日 HH:mm")

        @Volatile
        private var instance: ReminderScheduler? = null

        fun get(context: Context): ReminderScheduler =
            instance ?: synchronized(this) {
                instance ?: ReminderScheduler(context).also { instance = it }
            }
    }
}
