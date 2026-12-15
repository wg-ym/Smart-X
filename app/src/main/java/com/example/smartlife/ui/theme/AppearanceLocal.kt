package com.example.smartlife.ui.theme

import androidx.compose.runtime.compositionLocalOf
import com.example.smartlife.model.AppearanceSettings

/**
 * 当前生效的外观设置。
 *
 * 为什么要用 CompositionLocal 而不是层层传参：
 * 液态玻璃的效果参数（开关、不透明度）要被 InfoCard / SectionCard 读到，
 * 而这两个组件的签名被要求保持不变，它们散落在课表、今日、详情、设置四个页面里。
 * 走 CompositionLocal 就不用改任何调用点。
 *
 * 默认值给一份 [AppearanceSettings] 而不是抛异常：
 * Preview、登录页这类没有套 [SmartLifeTheme(appearance=…)] 的地方也要能渲染。
 */
val LocalAppearance = compositionLocalOf { AppearanceSettings() }
