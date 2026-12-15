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
 * 学习通作业 / 考试的截止前提醒。
 *
 * 为什么要单独一个 receiver：它的 PendingIntent action 必须和上课提醒、自建待办都不同，
 * [ReminderScheduler] 才能分别撤销，否则取消作业提醒会把上课闹钟一起清掉。
 *
 * 复用待办那一组通知渠道：对用户来说「我的备忘到点了」和「作业快截止了」
 * 是同一类打扰，拆成两套渠道只会让系统设置页更难懂。
 */
class DeadlineReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_DEADLINE_REMINDER) return

        val title = intent.getStringExtra(EXTRA_DEADLINE_TITLE).orEmpty().ifBlank { "有东西快截止了" }
        val body = intent.getStringExtra(EXTRA_DEADLINE_BODY).orEmpty()
        val dueAtMillis = intent.getLongExtra(EXTRA_DEADLINE_DUE_AT, 0L)
        val notificationId = intent.getIntExtra(EXTRA_DEADLINE_NOTIFICATION_ID, title.hashCode())
        val exact = intent.getBooleanExtra(EXTRA_DEADLINE_ALARM_EXACT, true)

        // 通知被关掉是常见的正常状态（用户自己的选择），不是异常，静默结束即可。
        if (!notificationsAllowed(context)) {
            Log.i(TAG, "通知被系统关闭，跳过截止提醒：$title")
            return
        }

        val settings = readToggleSettings(context)
        ReminderChannels.ensureChannels(context)

        val text = body.ifBlank { "去 App 里看一下截止时间" }
        val builder = NotificationCompat.Builder(
            context,
            ReminderChannels.todoChannelIdFor(settings.sound, settings.vibrate)
        )
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSubText(remainingText(dueAtMillis, exact))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setContentIntent(openAppIntent(context, notificationId))

        if (settings.sound) builder.setDefaults(NotificationCompat.DEFAULT_SOUND)
        if (settings.vibrate) builder.setVibrate(ReminderChannels.TODO_VIBRATION_PATTERN)

        runCatching {
            NotificationManagerCompat.from(context).notify(notificationId, builder.build())
        }.onFailure {
            Log.w(TAG, "发送截止提醒失败：$title", it)
        }

        Log.d(TAG, "已提醒截止项 $title")
    }

    /**
     * 用触发时刻和截止时刻反算剩余时间，而不是相信排程时的提前量：
     * 不精确闹钟会被系统推迟，用提前量会说出「还有 2 小时」而实际只剩 20 分钟。
     */
    private fun remainingText(dueAtMillis: Long, exact: Boolean): String {
        if (dueAtMillis <= 0L) return if (exact) "快到截止时间了" else "快到截止时间了（系统可能稍晚送达）"
        val remaining = TimeUnit.MILLISECONDS.toMinutes(dueAtMillis - System.currentTimeMillis()).toInt()
        if (remaining <= 0) return "已经到截止时间了"
        val span = when {
            remaining >= 24 * 60 -> {
                val days = remaining / (24 * 60)
                val hours = (remaining % (24 * 60)) / 60
                if (hours == 0) "$days 天" else "$days 天 $hours 小时"
            }
            remaining >= 60 -> {
                val hours = remaining / 60
                val rest = remaining % 60
                if (rest == 0) "$hours 小时" else "$hours 小时 $rest 分钟"
            }
            else -> "$remaining 分钟"
        }
        return if (exact) "还有 $span 截止" else "还有约 $span 截止（系统可能稍晚送达）"
    }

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

    private fun notificationsAllowed(context: Context): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    /** 读触发时刻的设置，而不是排程时的：用户可能中途关掉了声音。 */
    private fun readToggleSettings(context: Context): ToggleSettings = runCatching {
        val reminder = AppRepository.get(context).current.reminder
        ToggleSettings(sound = reminder.sound, vibrate = reminder.vibrate)
    }.getOrDefault(ToggleSettings(sound = true, vibrate = true))

    private data class ToggleSettings(val sound: Boolean, val vibrate: Boolean)

    companion object {
        private const val TAG = "DeadlineReminder"

        const val ACTION_DEADLINE_REMINDER = "com.example.smartlife.action.DEADLINE_REMINDER"

        const val EXTRA_DEADLINE_TITLE = "deadlineTitle"
        const val EXTRA_DEADLINE_BODY = "deadlineBody"
        const val EXTRA_DEADLINE_DUE_AT = "deadlineDueAt"
        const val EXTRA_DEADLINE_NOTIFICATION_ID = "deadlineNotificationId"
        const val EXTRA_DEADLINE_ALARM_EXACT = "deadlineAlarmExact"
    }
}
