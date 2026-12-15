package com.example.smartlife.ui.appearance

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.smartlife.ui.theme.LocalAppearance
import com.example.smartlife.ui.theme.isDarkSurface

/**
 * 悬浮的液态玻璃底栏。
 *
 * 与 Material3 的 [androidx.compose.material3.NavigationBar] 的区别：
 * 标准 NavigationBar 是贴着屏幕底边、通栏、实色的一条；
 * 这里是一条**四周留白、圆角、半透明**的胶囊，背景图能透过它，
 * 选中项用一块高亮胶囊包住，视觉上像浮在内容之上。
 *
 * 它只负责画，不持有状态：选中项和点击回调都由调用方传入，
 * 这样底部导航换皮不影响原来那套 rememberSaveable 的 tab 逻辑。
 *
 * @param items 标签文字，顺序即显示顺序
 * @param selectedIndex 当前选中项下标
 * @param onSelect 点击回调
 */
@Composable
fun GlassBottomBar(
    items: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val appearance = LocalAppearance.current
    val glass = appearance.glassEnabled
    val dark = MaterialTheme.colorScheme.isDarkSurface()
    val accent = MaterialTheme.colorScheme.primary
    // 胶囊形状：高度的一半，改高度时圆角自动跟着变，不会变成「方角胶囊」。
    val capsuleHeight = 62.dp
    val shape = RoundedCornerShape(capsuleHeight / 2)

    // 外层负责留白和避让手势条，内层负责画胶囊，分工清楚才不会把 padding 算两次。
    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 10.dp)
    ) {
        val base = MaterialTheme.colorScheme.surface
        var inner = Modifier
            .fillMaxWidth()
            .height(capsuleHeight)
            .clip(shape)

        inner = if (glass) {
            val opacity = appearance.glassOpacity.coerceIn(0, 100) / 100f
            inner
                // 底栏浮在内容之上，太透会让文字压在课程块上，所以给一个下限，
                // 只对底栏生效，不动用户在外观页给卡片设的百分比。
                .background(base.copy(alpha = (opacity * 0.9f + 0.25f).coerceAtMost(1f)))
                .background(
                    Brush.linearGradient(
                        listOf(
                            Color.White.copy(alpha = 0.20f),
                            accent.copy(alpha = 0.10f),
                            Color.White.copy(alpha = 0.08f)
                        )
                    )
                )
                .border(
                    BorderStroke(1.dp, Color.White.copy(alpha = if (dark) 0.50f else 0.55f)),
                    shape
                )
        } else {
            inner.background(base)
        }

        Row(
            modifier = inner.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            items.forEachIndexed { index, label ->
                val selected = index == selectedIndex
                // 选中项的高亮胶囊做颜色过渡，切换 tab 时不会突然跳一下。
                val pillColor by animateColorAsState(
                    targetValue = if (selected) {
                        accent.copy(alpha = if (glass) 0.22f else 0.16f)
                    } else {
                        Color.Transparent
                    },
                    animationSpec = tween(durationMillis = 180),
                    label = "tabPill"
                )
                val textColor by animateColorAsState(
                    targetValue = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                    animationSpec = tween(durationMillis = 180),
                    label = "tabText"
                )
                val interaction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(pillColor)
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                            role = Role.Tab
                        ) { onSelect(index) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = textColor,
                        modifier = Modifier.widthIn(min = 0.dp)
                    )
                }
            }
        }
    }
}
