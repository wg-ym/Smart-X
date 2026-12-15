package com.example.smartlife.reminder

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.smartlife.MainActivity
import com.example.smartlife.data.AppRepository
import java.util.concurrent.TimeUnit

/**
 * 用户自建待办的到点提醒。
 *
 * 与 [ReminderReceiver]（上课提醒）分成两个 receiver 的原因：
 * 两者的 PendingIntent action 必须不同，[ReminderScheduler] 才能分开撤销；
 * 通知渠道也分开，用户可以在系统设置里只关掉其中一类。
 */
class TodoReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        // 显式 Intent 理论上只会带这个 action，仍做一次防御，避免被外部伪造的 Intent 触发。
        if (intent.action != ACTION_TODO_REMINDER) return

        val title = intent.getStringExtra(EXTRA_TODO_TITLE).orEmpty().ifBlank { "待办提醒" }
        val note = intent.getStringExtra(EXTRA_TODO_NOTE).orEmpty()
        val courseName = intent.getStringExtra(EXTRA_TODO_COURSE).orEmpty()
        val dueAtMillis = intent.getLongExtra(EXTRA_TODO_DUE_AT, 0L)
        val dueText = intent.getStringExtra(EXTRA_TODO_DUE_TEXT).orEmpty()
        val notificationId = intent.getIntExtra(EXTRA_TODO_NOTIFICATION_ID, title.hashCode())
        val exact = intent.getBooleanExtra(EXTRA_TODO_ALARM_EXACT, true)

        // 没授权通知就静默结束：这是常见的正常状态（用户关了通知），不是异常。
        if (!notificationsAllowed(context)) {
            Log.i(TAG, "通知被系统关闭，跳过待办提醒：$title")
            return
        }

        val settings = readToggleSettings(context)
        // 渠道必须在 notify 之前存在；幂等，重复创建不会重置用户改动。
        ReminderChannels.ensureChannels(context)

        // 正文优先用备注（那是用户自己想看的内容），没有备注才回落成到期时间 + 关联课程。
        val body = buildBody(note, dueText, courseName)
        val builder = NotificationCompat.Builder(
            context,
            ReminderChannels.todoChannelIdFor(settings.sound, settings.vibrate)
        )
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setSubText(buildSubText(dueAtMillis, exact))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setContentIntent(openAppIntent(context, notificationId))

        // 声音/震动的主开关在渠道上（渠道属性创建后不可改，所以按设置分渠道）。
        // 这里再在通知级设一遍作为兜底：少数 ROM 会丢失渠道的声音配置。
        // 复用上课提醒的 sound/vibrate 开关：用户对「提醒」这件事的偏好是同一份，
        // 没必要在设置页再做一组一模一样的开关。
        if (settings.sound) builder.setDefaults(NotificationCompat.DEFAULT_SOUND)
        if (settings.vibrate) builder.setVibrate(ReminderChannels.TODO_VIBRATION_PATTERN)

        runCatching {
            NotificationManagerCompat.from(context).notify(notificationId, builder.build())
        }.onFailure {
            // 例如用户在发送瞬间撤销了权限，或系统限制了通知数量；不能因此让 receiver 崩掉。
            Log.w(TAG, "发送待办通知失败：$title", it)
        }

        Log.d(TAG, "已提醒待办 $title（到期 $dueText）")
    }

    private fun buildBody(note: String, dueText: String, courseName: String): String {
        val trimmedNote = note.trim()
        if (trimmedNote.isNotEmpty()) return trimmedNote
        val parts = buildList {
            if (dueText.isNotBlank()) add("到期 $dueText")
            if (courseName.isNotBlank()) add(courseName)
        }
        return if (parts.isEmpty()) "该做这件事了" else parts.joinToString(" · ")
    }

    /**
     * 副文本说明离到期还有多久。
     *
     * 和上课提醒一样用「触发时刻 vs 到期时刻」反算，而不是信任排程时的提前量：
     * 不精确闹钟会被系统推迟，用提前量会说出「还有 15 分钟」而实际只剩 8 分钟。
     */
    private fun buildSubText(dueAtMillis: Long, exact: Boolean): String {
        if (dueAtMillis <= 0L) return if (exact) "到点了" else "到点了（系统可能稍晚送达）"
        val remaining = TimeUnit.MILLISECONDS.toMinutes(dueAtMillis - System.currentTimeMillis()).toInt()
        val late = !exact && remaining <= 0
        return when {
            remaining > 60 -> {
                val hours = remaining / 60
                val rest = remaining % 60
                val span = if (rest == 0) "$hours 小时" else "$hours 小时 $rest 分钟"
                if (exact) "还有 $span 到期" else "还有约 $span 到期（系统可能稍晚送达）"
            }
            remaining > 0 -> if (exact) "还有 $remaining 分钟到期" else "还有约 $remaining 分钟到期（系统可能稍晚送达）"
            late -> "已到期"
            else -> "到点了"
        }
    }

    /** 点击通知打开 App。用 SINGLE_TOP 避免 MainActivity 被重复实例化。 */
    private fun openAppIntent(context: Context, notificationId: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addCategory(Intent.CATEGORY_LAUNCHER)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            context,
            notificationId,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    /**
     * API 33+ 需要 POST_NOTIFICATIONS 运行时权限；更老的版本看系统总开关。
     * 任一条件不满足就当作「用户不想被打扰」，静默跳过而不是崩掉。
     */
    private fun notificationsAllowed(context: Context): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * 直接读仓库里的当前设置，而不是把 sound/vibrate 塞进 Intent：
     * 用户可能在排闹钟之后改了开关，通知应以触发时刻的设置为准。
     */
    private fun readToggleSettings(context: Context): ToggleSettings = runCatching {
        val reminder = AppRepository.get(context).current.reminder
        ToggleSettings(sound = reminder.sound, vibrate = reminder.vibrate)
    }.getOrDefault(ToggleSettings(sound = true, vibrate = true))

    /** 只搬运两个开关，避免把整个 ReminderSettings 塞进 receiver 的临时对象。 */
    private data class ToggleSettings(val sound: Boolean, val vibrate: Boolean)

    companion object {
        private const val TAG = "TodoReminderReceiver"

        const val ACTION_TODO_REMINDER = "com.example.smartlife.action.TODO_REMINDER"

        const val EXTRA_TODO_TITLE = "todoTitle"
        const val EXTRA_TODO_NOTE = "todoNote"
        const val EXTRA_TODO_COURSE = "todoCourse"

        /** 到期时刻的绝对毫秒值：通知里按触发时刻算「还剩多久」，比提前量更准。 */
        const val EXTRA_TODO_DUE_AT = "todoDueAt"

        /** 到期的展示文本（M月d日 HH:mm）。带过来是为了避免 receiver 里再做一次时区换算。 */
        const val EXTRA_TODO_DUE_TEXT = "todoDueText"
        const val EXTRA_TODO_NOTIFICATION_ID = "todoNotificationId"

        /** 这次闹钟是否为精确闹钟；不精确时通知文案不承诺精确时间。 */
        const val EXTRA_TODO_ALARM_EXACT = "todoAlarmExact"
    }
}
