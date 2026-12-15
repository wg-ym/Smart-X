package com.example.smartlife.ui.appearance

import com.example.smartlife.model.AppearanceSettings

/**
 * 外观设置页的全部事件出口。
 *
 * 和 SettingsActions 一样收在一个类里：外观页以后加项（比如动态背景、
 * 字号）只改这个 data class，不用回头改 AppearanceScreen 的形参、也不用改接线处。
 * 全部带默认值，接线方可以只实现关心的几个。
 */
data class AppearanceActions(
    /** 任何一项改动都整体回传一份完整设置，落盘交给上层仓储 */
    val onAppearanceChange: (AppearanceSettings) -> Unit = {},
    /** 恢复默认外观。单独给一个入口，是因为它还要顺手清掉已复制的背景图文件 */
    val onReset: () -> Unit = {}
)
