package com.example.smartlife.ui.settings

import com.example.smartlife.model.SectionTime
import java.time.LocalDate

/**
 * 设置页的全部事件出口。收在一个类里，
 * 这样增删回调不用改 SettingsScreen 的形参列表，也不用反复改 AppRoot。
 */
data class SettingsActions(
    val onLogin: () -> Unit = {},
    val onLogout: () -> Unit = {},
    val onSync: () -> Unit = {},
    val onExportRaw: () -> Unit = {},
    val onShareRawDump: (String) -> Unit = {},
    val onDismissExport: () -> Unit = {},
    val onReminderEnabledChange: (Boolean) -> Unit = {},
    val onDefaultLeadChange: (Int) -> Unit = {},
    val onSoundChange: (Boolean) -> Unit = {},
    val onVibrateChange: (Boolean) -> Unit = {},
    val onTermStartChange: (LocalDate?) -> Unit = {},
    val onTotalWeeksChange: (Int) -> Unit = {},
    /** groupId 决定改哪一套作息；默认那套传 SectionTimes.DEFAULT_GROUP_ID */
    val onSectionTimeChange: (groupId: String, index: Int, start: String, end: String) -> Unit =
        { _, _, _, _ -> },
    /** 改某一套作息的节数 */
    val onSectionCountChange: (groupId: String, count: Int) -> Unit = { _, _ -> },
    /** 给整门课换作息；groupId 传 null 表示跟随默认 */
    val onSessionGroupChange: (courseId: String, groupId: String?) -> Unit = { _, _ -> },
    /** 只给某一条时段换作息（同一门课在多个校区都有排课时用） */
    val onSessionGroupChangeByKey: (sessionKey: String, groupId: String?) -> Unit = { _, _ -> },
    /**
     * 恢复默认作息（把默认那套的节次和时间还原成内置的 12 节）。
     *
     * 这一项是原有功能，不在最初的接口约定里；加在末尾且有默认值，
     * 所以不影响 AppRoot 的既有调用。
     */
    /** 恢复默认作息（把默认那套的节次和时间还原成内置的 12 节）。 */
    val onResetSections: () -> Unit = {},

    /** 一次写入整套作息（批量粘贴用），整体替换指定那套。 */
    val onSectionBulkChange: (groupId: String, sections: List<SectionTime>) -> Unit = { _, _ -> },

    /** 打开「外观」全屏页（主题色 / 液态玻璃 / 背景图）。 */
    val onOpenAppearance: () -> Unit = {},

    /** 检查 GitHub 上有没有新版本。 */
    val onCheckUpdate: () -> Unit = {},

    /** 下载已经发现的新版本 APK。 */
    val onDownloadUpdate: () -> Unit = {},

    /** 安装已经下载好的 APK。 */
    val onInstallUpdate: (String) -> Unit = {},

    /** 把更新提示（已是最新 / 失败）关掉。 */
    val onDismissUpdate: () -> Unit = {}
)
