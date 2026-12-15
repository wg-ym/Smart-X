package com.example.smartlife.reminder

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.smartlife.data.AppRepository

/**
 * 系统级事件后补排提醒。
 *
 * 为什么需要它：AlarmManager 里的闹钟在以下情况会失效或时间点算错——
 * - 重启：系统清空所有闹钟；
 * - 用户手动改系统时间：RTC 闹钟的绝对时间戳不再对应「课前 N 分钟」；
 * - 切换时区：同样的绝对时间戳落到本地就是另一个时刻；
 * - 应用覆盖安装/升级：闹钟会被清掉；
 * - 用户在系统设置里授予精确闹钟权限：之前的闹钟已按不精确方式降级排好，需要升级重排。
 *
 * 每个事件都做全量重排（[ReminderScheduler.rescheduleAll]）而不是补一条：
 * 时间/时区变化会影响所有未来提醒，全量重排才是正确的语义，课程数量只有几十条，开销可接受。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action !in HANDLED_ACTIONS) return

        Log.i(TAG, "收到 $action，开始重排提醒")
        runCatching {
            // 先读当前数据再排：仓库内部是同步读 SharedPreferences 的，receiver 里可以直接用。
            val data = AppRepository.get(context).current
            ReminderScheduler.get(context).rescheduleAll(data)
        }.onFailure {
            // receiver 里抛异常会直接 ANR/崩溃提示，重排失败本身不该惊动用户。
            Log.e(TAG, "重排提醒失败（$action）", it)
        }
    }

    companion object {
        private const val TAG = "BootReceiver"

        private val HANDLED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            // API 31+：用户在系统设置里授予精确闹钟权限后会收到这个广播，此时应把降级的闹钟改成精确的。
            // 实测（Android 17 / API 37）：授予时会收到；撤销时不会收到任何广播，
            // 且系统会把已排的精确闹钟一并取消（Removal history 里 Reason=exact_alarm_permission_revoked），
            // 所以撤销后只能等下一次启动/开机/改时间才能重新排上。
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
        )
    }
}
