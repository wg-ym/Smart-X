package com.example.smartlife.updater

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File

/**
 * 把下载好的 APK 交给系统安装器。
 *
 * 用 FileProvider 生成的 content:// 地址：targetSdk 37 上 file:// 会被
 * FileUriExposedException 拦下。安装前还要确认「允许安装未知应用」这个开关，
 * 没开就先把用户带到系统设置页，否则点了安装毫无反应。
 */
object UpdateInstaller {

    private const val MIME_APK = "application/vnd.android.package-archive"

    /** 当前版本是否已被允许安装未知来源 APK。 */
    fun canInstall(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    /** 跳到系统的「允许安装未知应用」页面。 */
    fun openInstallPermission(context: Context) {
        runCatching {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + context.packageName)
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    /**
     * 拉起系统安装器。返回值表示是否成功把 Intent 发出去，
     * 真正的安装确认仍在系统的对话框里由用户点。
     */
    fun install(context: Context, apk: File): Boolean {
        if (!apk.exists()) return false
        return runCatching {
            val uri = FileProvider.getUriForFile(
                context,
                context.packageName + ".fileprovider",
                apk
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, MIME_APK)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
