package com.example.smartlife.reminder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.util.Log
import com.example.smartlife.R

/**
 * 通知渠道配置。
 *
 * 为什么要建 4 个渠道：从 Android 8.0 起，声音与震动是 **渠道** 属性，
 * 渠道一旦创建，`setSound`/`enableVibration` 的后续修改会被系统忽略（只能卸载重装才重置）。
 * 而 App 的「声音」「震动」是两个互相独立的开关，一共 4 种组合；只用一个渠道的话，
 * 用户在设置页切换开关后不重启应用根本不生效。所以按 (sound, vibrate) 四种组合各建一个渠道，
 * 发通知时按当前设置挑渠道——这是让设置真正生效的唯一可靠做法。
 *
 * `setDefaults`/`setVibrate` 这类通知级设置从 API 26 起已不参与振动决策，
 * 我们在应用内仍然顺手设置一份（见 ReminderReceiver），但以渠道为准。
 */
internal object ReminderChannels {

    /** 契约规定的固定渠道 id：声音 + 震动（默认开箱状态）。 */
    const val BASE_ID = "smart_life_class_reminder"
    private const val SOUND_ONLY_ID = "smart_life_class_reminder_sound_only"
    private const val VIBRATE_ONLY_ID = "smart_life_class_reminder_vibrate_only"

    /**
     * 静音渠道用带 `_v2` 的新 id。
     *
     * 原因：v1.5.4 及更早版本把静音渠道建成 `IMPORTANCE_LOW`，而渠道的 importance
     * **创建后不能修改**。原本想「删掉再重建」，实测无效 —— Android 会记住被删过的
     * 渠道，同 id 重建时把旧设置原样还回来（日志里连着三轮都是
     * 「旧 importance=2 会被系统折叠，删除重建为 3」，重建成 3 之后读回来仍是 2）。
     * 所以只能换 id：老渠道留着不动（用户可自行删除），新通知一律发到 `_v2` 上。
     */
    private const val SILENT_ID = "smart_life_class_reminder_silent_v2"
    private const val LEGACY_SILENT_ID = "smart_life_class_reminder_silent"

    /**
     * 待办提醒单独一组渠道。
     *
     * 不跟上课提醒共用渠道的理由：系统设置里用户能按渠道单独关掉，
     * 「上课提醒太吵想关掉，但我的备忘还得提醒我」是完全合理的诉求，
     * 共用渠道就没法只关一半。同样按 (sound, vibrate) 拆分，原因见类注释。
     */
    private const val TODO_BASE_ID = "smart_life_todo_reminder"
    private const val TODO_SOUND_ONLY_ID = "smart_life_todo_reminder_sound_only"
    private const val TODO_VIBRATE_ONLY_ID = "smart_life_todo_reminder_vibrate_only"
    /** 同上课提醒，静音渠道换成新 id，理由见 `SILENT_ID`。 */
    private const val TODO_SILENT_ID = "smart_life_todo_reminder_silent_v2"
    private const val TODO_LEGACY_SILENT_ID = "smart_life_todo_reminder_silent"

    /** 上课提醒的震动节奏：等 0ms，震 400ms，停 200ms，再震 400ms。 */
    val VIBRATION_PATTERN: LongArray = longArrayOf(0, 400, 200, 400)

    /** 待办提醒的震动节奏更短：它不像赶教室那样有硬时间窗。 */
    val TODO_VIBRATION_PATTERN: LongArray = longArrayOf(0, 250, 150, 250)

    fun channelIdFor(sound: Boolean, vibrate: Boolean): String = when {
        sound && vibrate -> BASE_ID
        sound -> SOUND_ONLY_ID
        vibrate -> VIBRATE_ONLY_ID
        else -> SILENT_ID
    }

    fun todoChannelIdFor(sound: Boolean, vibrate: Boolean): String = when {
        sound && vibrate -> TODO_BASE_ID
        sound -> TODO_SOUND_ONLY_ID
        vibrate -> TODO_VIBRATE_ONLY_ID
        else -> TODO_SILENT_ID
    }

    /**
     * 幂等创建全部渠道。已经存在的渠道调用 createNotificationChannels 不会重置用户改动，
     * 所以可以放心在每次发通知前调用一次。
     *
     * 静音渠道换成了 `_v2`：老版本的静音渠道是 `IMPORTANCE_LOW`，创建后不可修改，
     * 而「同 id 删掉重建」实测无效（系统会把旧设置还回来，见 `SILENT_ID` 注释）。
     * 这里顺手把旧 id 的渠道删掉，免得用户在系统设置里看到两个名字一样的静音渠道。
     */
    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val baseName = context.getString(R.string.reminder_channel_name)
        val baseDesc = context.getString(R.string.reminder_channel_desc)
        val todoName = context.getString(R.string.todo_channel_name)
        val todoDesc = context.getString(R.string.todo_channel_desc)
        manager.createNotificationChannels(
            listOf(
                buildChannel(BASE_ID, baseName, baseDesc, sound = true, vibrate = true),
                buildChannel(SOUND_ONLY_ID, "$baseName（仅声音）", "$baseDesc，不震动", sound = true, vibrate = false),
                buildChannel(VIBRATE_ONLY_ID, "$baseName（仅震动）", "$baseDesc，不响铃", sound = false, vibrate = true),
                buildChannel(SILENT_ID, "$baseName（静音）", "$baseDesc，不响铃不震动", sound = false, vibrate = false),
                buildChannel(TODO_BASE_ID, todoName, todoDesc, sound = true, vibrate = true, pattern = TODO_VIBRATION_PATTERN),
                buildChannel(TODO_SOUND_ONLY_ID, "$todoName（仅声音）", "$todoDesc，不震动", sound = true, vibrate = false),
                buildChannel(TODO_VIBRATE_ONLY_ID, "$todoName（仅震动）", "$todoDesc，不响铃", sound = false, vibrate = true, pattern = TODO_VIBRATION_PATTERN),
                buildChannel(TODO_SILENT_ID, "$todoName（静音）", "$todoDesc，不响铃不震动", sound = false, vibrate = false)
            )
        )
        for (legacy in listOf(LEGACY_SILENT_ID, TODO_LEGACY_SILENT_ID)) {
            if (runCatching { manager.getNotificationChannel(legacy) }.getOrNull() != null) {
                Log.i("ReminderChannels", "删除旧版静音渠道 $legacy（importance 会被系统折叠，已换成 _v2）")
                runCatching { manager.deleteNotificationChannel(legacy) }
            }
        }
    }

    private fun buildChannel(
        id: String,
        name: String,
        description: String,
        sound: Boolean,
        vibrate: Boolean,
        pattern: LongArray = VIBRATION_PATTERN
    ): NotificationChannel {
        // 有声或震动的渠道用 HIGH（会悬浮提示、不被免打扰静默折叠）。
        // 全关的「只留通知」渠道用 DEFAULT 而**不是** LOW：真机反馈过，
        // 只关声音震动、保留通知的待办，App 在后台到点后看不到通知，点开 App 才看到。
        // LOW 渠道的通知会被系统折叠、后台时还可能被推迟投递；
        // 而用户要的是「安静，但状态栏上必须有」——那正是 DEFAULT 的行为。
        // 是否发声、是否震动由 setSound/enableVibration 决定，与 importance 无关。
        val importance =
            if (sound || vibrate) NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_DEFAULT
        return NotificationChannel(id, name, importance).apply {
            this.description = description
            enableVibration(vibrate)
            if (vibrate) vibrationPattern = pattern
            if (sound) {
                setSound(
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                    AudioAttributes.Builder()
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                        .build()
                )
            } else {
                // 显式清空，避免某些 ROM 从模板继承默认提示音。
                setSound(null, null)
            }
            // 锁屏可见：上课提醒属于「看到就能避免迟到」的信息，不做隐私隐藏。
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
    }
}
