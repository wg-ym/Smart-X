package com.example.smartlife

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.smartlife.di.ServiceLocator
import com.example.smartlife.ui.AppRoot
import com.example.smartlife.ui.appearance.AppBackground
import com.example.smartlife.ui.theme.SmartLifeTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // 服务定位器必须在任何界面访问仓库前初始化。
        ServiceLocator.init(this)

        // 通知渠道尽早建好，避免第一次提醒时因渠道晚建而丢声音/震动设置。
        runCatching { ServiceLocator.reminderScheduler.ensureChannel() }

        setContent {
            // 外观设置存在仓库里，主题和背景图都必须跟着它实时变，
            // 否则用户在设置页调完色要杀进程才生效。
            val data by ServiceLocator.repository.data.collectAsStateWithLifecycle()
            val appearance = data.appearance

            SmartLifeTheme(appearance) {
                // AppBackground 必须在最外层：Scaffold 不传 containerColor 时用不透明的
                // colorScheme.background，包在里面会把背景图整块盖住。
                AppBackground(appearance = appearance) {
                    AppRoot()
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // 回到前台时补排一次：防止系统清掉闹钟或用户在别处改过时间。
        runCatching {
            ServiceLocator.reminderScheduler.scheduleNext(ServiceLocator.repository.current)
        }
    }
}
