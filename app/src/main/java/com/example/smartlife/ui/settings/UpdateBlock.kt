package com.example.smartlife.ui.settings

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.smartlife.ui.UpdateUiState

/**
 * 「检查更新」区块，放在设置页「关于」卡片里。
 *
 * 检查更新是纯网络请求，跟是否登录学习通无关，所以不需要 isLoggedIn。
 * 下载完成后不会自动安装——安装要用户自己点，避免偷偷换掉 App。
 */
@Composable
internal fun UpdateBlock(
    updateState: UpdateUiState,
    actions: SettingsActions
) {
    val busy = updateState is UpdateUiState.Checking || updateState is UpdateUiState.Downloading
    val available = (updateState as? UpdateUiState.Available)?.info
    val downloading = updateState as? UpdateUiState.Downloading
    val ready = updateState as? UpdateUiState.Ready
    val upToDate = updateState as? UpdateUiState.UpToDate
    val failure = (updateState as? UpdateUiState.Failed)?.message

    Spacer(Modifier.height(12.dp))

    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(
            onClick = {
                if (available != null) actions.onDownloadUpdate() else actions.onCheckUpdate()
            },
            enabled = !busy
        ) {
            Text(
                when {
                    updateState is UpdateUiState.Checking -> "正在检查…"
                    downloading != null -> "正在下载…"
                    available != null -> "下载更新"
                    else -> "检查更新"
                }
            )
        }
        // 已经下载好时再放一个「安装」在旁边，省得用户去翻 updates 目录。
        if (ready != null) {
            Spacer(Modifier.width(12.dp))
            Button(onClick = { actions.onInstallUpdate(ready.apkPath) }) {
                Text("安装")
            }
        }
    }

    if (available != null) {
        Spacer(Modifier.height(8.dp))
        Text(
            text = "发现新版本 ${available.version}",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium
        )
        if (available.sizeBytes > 0L) {
            Text(
                text = "安装包 " + sizeText(available.sizeBytes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (available.notes.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = available.notes,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    if (downloading != null) {
        Spacer(Modifier.height(8.dp))
        val total = downloading.total
        if (total > 0L) {
            LinearProgressIndicator(
                progress = { (downloading.downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) },
                modifier = Modifier.width(240.dp)
            )
        } else {
            LinearProgressIndicator(modifier = Modifier.width(240.dp))
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (total > 0L) {
                "已下载 " + sizeText(downloading.downloaded) + " / " + sizeText(total)
            } else {
                "已下载 " + sizeText(downloading.downloaded)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    if (ready != null) {
        Spacer(Modifier.height(8.dp))
        Text(
            text = "新版本 ${ready.info.version} 已下载完成，点「安装」交给系统安装器。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    if (upToDate != null) {
        Spacer(Modifier.height(8.dp))
        Text(
            text = "已经是最新版本（${upToDate.current}）。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        TextButton(onClick = actions.onDismissUpdate) { Text("知道了") }
    }

    if (failure != null) {
        Spacer(Modifier.height(8.dp))
        Text(
            text = failure,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error
        )
        TextButton(onClick = actions.onDismissUpdate) { Text("知道了") }
    }
}

/** 字节大小文案，手算不跟随 Locale。 */
private fun sizeText(bytes: Long): String {
    if (bytes < 1024L) return bytes.toString() + " B"
    val kb = bytes / 1024L
    return if (kb < 1024L) kb.toString() + " KB" else (kb / 1024L).toString() + " MB"
}
