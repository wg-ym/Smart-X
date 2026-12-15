package com.example.smartlife.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.smartlife.ui.appearance.LiquidGlassCard

/**
 * 引导/空态卡片：一句标题 + 一段说明 + 一个主按钮。
 *
 * 未登录、空课表、空数据这些场景都复用它，保证空态看起来是一致的，
 * 而不是一堆零散的文字。
 *
 * 底色交给 LiquidGlassCard：它按当前外观设置在「实色」和「液态玻璃」之间切换。
 * 实色态这里必须显式传 surfaceVariant@50%，才能和 v1.1 的外观逐像素一致。
 */
@Composable
fun InfoCard(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actionText: String? = null,
    actionEnabled: Boolean = true,
    onAction: (() -> Unit)? = null
) {
    LiquidGlassCard(
        modifier = modifier,
        contentPadding = PaddingValues(20.dp),
        solidColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (actionText != null && onAction != null) {
            Spacer(Modifier.height(16.dp))
            Button(onClick = onAction, enabled = actionEnabled) {
                Text(actionText)
            }
        }
    }
}

/**
 * 设置页/详情页的通用分组卡片。
 *
 * @param title 分组标题，可空
 */
@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    content: @Composable () -> Unit
) {
    LiquidGlassCard(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        // 与旧版一致：只有底色是 surface，没有描边也没有阴影。
        solidColor = MaterialTheme.colorScheme.surface
    ) {
        if (title != null) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(12.dp))
        }
        content()
    }
}

/**
 * 左侧标签 + 右侧数值的一行，用于只读信息展示。
 *
 * 数值用 weight(fill = false)：Row 会先量出标签的固有宽度，再把剩下的空间交给数值，
 * 于是数值再长也只会自己换行，不会把标签挤成逐字一列（详情页曾经就是这样崩的）。
 */
@Composable
fun LabeledRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f, fill = false),
            textAlign = TextAlign.End
        )
    }
}

/** 左侧标题 + 右侧开关的一行。 */
@Composable
fun SwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: @Composable (() -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        if (trailing != null) {
            trailing()
        } else {
            androidx.compose.material3.Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
    }
}

/**
 * 页面顶部的标题行，带一个可选的返回按钮（项目没有图标库，用文字）。
 *
 * [statusBarInset] 用于全屏页（详情、外观）：它们不走 Scaffold，没有 innerPadding 帮忙避让状态栏，
 * 而 MainActivity 开了 enableEdgeToEdge，不加这层 padding 标题会被系统通知栏压住。
 * 由 Scaffold 包着的页面不要开，否则会重复让位。
 */
@Composable
fun TitleBar(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    actions: @Composable (() -> Unit)? = null,
    statusBarInset: Boolean = false
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (statusBarInset) Modifier.statusBarsPadding() else Modifier)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            androidx.compose.material3.TextButton(onClick = onBack) {
                Text("返回")
            }
        } else {
            Spacer(Modifier.width(12.dp))
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f)
        )
        actions?.invoke()
    }
}
