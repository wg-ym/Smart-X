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
 * 闹钟到点后真正发通知的接收器。
 *
 * 之所以把「发通知」放在 receiver 而不是让 PendingIntent 直接指向 Activity：
 * 闹钟触发时用户大概率不在 App 里，也不该强行拉起界面；通知更礼貌。
 * 用户点击通知才打开 [MainActivity]。
 */
class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        // 显式 Intent 理论上只会带这个 action，仍做一次防御，避免被外部伪造的 Intent 触发。
        if (intent.action != ACTION_CLASS_REMINDER) return

        val courseName = intent.getStringExtra(EXTRA_COURSE_NAME).orEmpty().ifBlank { "上课提醒" }
        val location = intent.getStringExtra(EXTRA_LOCATION).orEmpty()
        val campus = intent.getStringExtra(EXTRA_CAMPUS).orEmpty()
        val startTime = intent.getStringExtra(EXTRA_START_TIME).orEmpty()
        val endTime = intent.getStringExtra(EXTRA_END_TIME).orEmpty()
        val startEpochMillis = intent.getLongExtra(EXTRA_START_EPOCH_MILLIS, 0L)
        val leadMinutes = intent.getIntExtra(EXTRA_LEAD_MINUTES, 0)
        val notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, courseName.hashCode())
        val exact = intent.getBooleanExtra(EXTRA_ALARM_EXACT, true)

        // 没授权通知就静默结束：这是常见的正常状态（用户关了通知），不是异常。
        if (!notificationsAllowed(context)) {
            Log.i(TAG, "通知被系统关闭，跳过发送：$courseName")
            return
        }

        val settings = readReminderSettings(context)
        // 渠道必须在 notify 之前存在；幂等，重复创建不会重置用户改动。
        ReminderChannels.ensureChannels(context)

        val body = buildBody(startTime, location, campus)
        val builder = NotificationCompat.Builder(
            context,
            ReminderChannels.channelIdFor(settings.sound, settings.vibrate)
        )
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(courseName)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setSubText(buildSubText(leadMinutes, startEpochMillis, exact))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setContentIntent(openAppIntent(context, notificationId))

        // 声音/震动的主开关在渠道上（渠道属性创建后不可改，所以按设置分渠道）。
        // 这里再在通知级设一遍作为兜底：少数 ROM 会丢失渠道的声音配置。
        if (settings.sound) builder.setDefaults(NotificationCompat.DEFAULT_SOUND)
        if (settings.vibrate) builder.setVibrate(ReminderChannels.VIBRATION_PATTERN)

        runCatching {
            NotificationManagerCompat.from(context).notify(notificationId, builder.build())
        }.onFailure {
            // 例如用户在发送瞬间撤销了权限，或系统限制了通知数量；不能因此让 receiver 崩掉。
            Log.w(TAG, "发送上课通知失败：$courseName", it)
        }

        if (endTime.isNotBlank()) {
            Log.d(TAG, "已提醒 $courseName（$startTime-$endTime，提前 $leadMinutes 分钟）")
        }
    }

    private fun buildBody(startTime: String, location: String, campus: String): String {
        val safeStart = startTime.ifBlank { "--:--" }
        // 校区放在地点前面：校区在前用户先判断「要不要现在出发」，教室号在后才好找。
        val where = when {
            campus.isBlank() -> location
            location.isBlank() -> campus
            else -> "$campus $location"
        }
        return if (where.isBlank()) "$safeStart 上课" else "$safeStart 在 $where 上课"
    }

    /**
     * 副文本说明还剩多少分钟。
     *
     * 优先用闹钟触发时刻与上课时间戳算剩余分钟：不精确闹钟可能被系统推迟，
     * 用排程时的 leadMinutes 会说出「还有 15 分钟」而实际只剩 8 分钟。
     * 拿不到时间戳时退回 leadMinutes。
     */
    private fun buildSubText(leadMinutes: Int, startEpochMillis: Long, exact: Boolean): String {
        val remaining = if (startEpochMillis > 0L) {
            TimeUnit.MILLISECONDS.toMinutes(startEpochMillis - System.currentTimeMillis()).toInt()
        } else {
            leadMinutes
        }

        if (!exact) {
            return if (remaining <= 0) "上课时间到了" else "还有约 $remaining 分钟上课（系统可能稍晚送达）"
        }
        if (remaining <= 0) return "上课时间到了"
        if (remaining < 60) return "还有 $remaining 分钟上课"
        val hours = remaining / 60
        val rest = remaining % 60
        return if (rest == 0) "还有 $hours 小时上课" else "还有 $hours 小时 $rest 分钟上课"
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
    private fun readReminderSettings(context: Context): ToggleSettings = runCatching {
        val reminder = AppRepository.get(context).current.reminder
        ToggleSettings(sound = reminder.sound, vibrate = reminder.vibrate)
    }.getOrDefault(ToggleSettings(sound = true, vibrate = true))

    /** 只搬运两个开关，避免把整个 ReminderSettings 塞进 receiver 的临时对象。 */
    private data class ToggleSettings(val sound: Boolean, val vibrate: Boolean)

    companion object {
        private const val TAG = "ReminderReceiver"

        const val ACTION_CLASS_REMINDER = "com.example.smartlife.action.CLASS_REMINDER"

        const val EXTRA_COURSE_NAME = "courseName"
        const val EXTRA_LOCATION = "location"

        /** 校区名。多校区学校里同一个教室号在不同校区，通知里必须带上。 */
        const val EXTRA_CAMPUS = "campus"
        const val EXTRA_START_TIME = "startTime"
        const val EXTRA_END_TIME = "endTime"
        const val EXTRA_LEAD_MINUTES = "leadMinutes"

        /** 上课时间的绝对毫秒值：通知里按触发时刻算「还剩几分钟」，比 leadMinutes 更准。 */
        const val EXTRA_START_EPOCH_MILLIS = "startEpochMillis"
        const val EXTRA_NOTIFICATION_ID = "notificationId"

        /** 这次闹钟是否为精确闹钟；不精确时通知文案不承诺精确时间。 */
        const val EXTRA_ALARM_EXACT = "alarmExact"
    }
}
