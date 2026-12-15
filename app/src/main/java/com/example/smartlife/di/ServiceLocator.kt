package com.example.smartlife.di

import android.content.Context
import com.example.smartlife.data.AppRepository
import com.example.smartlife.reminder.ReminderScheduler
import com.example.smartlife.session.SessionStore

/**
 * 极简服务定位器。项目规模不需要 DI 框架，但需要各模块拿到同一份实例。
 */
object ServiceLocator {

    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        if (appContext == null) {
            synchronized(this) {
                if (appContext == null) appContext = context.applicationContext
            }
        }
    }

    private fun requireContext(): Context =
        appContext ?: error("ServiceLocator.init(context) 必须先调用")

    val repository: AppRepository get() = AppRepository.get(requireContext())

    val sessionStore: SessionStore get() = SessionStore.get(requireContext())

    val reminderScheduler: ReminderScheduler get() = ReminderScheduler.get(requireContext())
}
