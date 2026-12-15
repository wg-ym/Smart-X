package com.example.smartlife.ui.appearance

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.example.smartlife.ui.theme.LocalAppearance
import com.example.smartlife.ui.theme.isDarkSurface

/**
 * 液态玻璃卡片的默认尺寸，集中放一处方便统一调。
 */
object LiquidGlassDefaults {
    /** 玻璃态圆角：比普通卡片更圆，配合高光边缘才像一块被磨圆的玻璃。 */
    val GlassShape: Shape = RoundedCornerShape(20.dp)

    /** 实色态圆角：对齐 Material3 Card 的默认 12dp，关闭玻璃后外观与 v1.1 一致。 */
    val SolidShape: Shape = RoundedCornerShape(12.dp)

    val BorderWidth = 1.dp
}

/**
 * 液态玻璃卡片。
 *
 * Compose 没有系统级的毛玻璃 API（真正的模糊要靠 RenderEffect / 反射抓背景，
 * minSdk 29 上行为不稳），所以这里用「叠加」模拟：
 * 半透明的 surface 打底 → 一层斜向高光渐变 → 一圈细白边。
 * 半透明是效果的关键：背景图铺在整个页面的最底层，
 * 卡片 alpha 越低，背后的海水/照片就越透出来。
 *
 * 用法上它替代 Card 的位置，内部自带 [ColumnScope]，
 * 所以原来的 `Card { Column(padding) { … } }` 可以变成
 * `LiquidGlassCard(contentPadding = padding) { … }`，内容代码不用重新缩进。
 *
 * @param shape 传 null 表示跟着 glassEnabled 自动选（玻璃 20dp / 实色 12dp）
 * @param solidColor 关闭玻璃时用的底色。每个卡片原本的实色底不一样
 *   （InfoCard 是 surfaceVariant 半透明、SectionCard 是 surface），
 *   所以由调用方给，才能保证关闭玻璃后和旧版一模一样。
 * @param tint 玻璃态下用来染色，默认取主色。今日页那张「正在上」大卡需要染成课程色，
 *   否则它会从一块彩色卡变成和普通卡片一样，丢掉「一眼看到当前课」的作用。
 */
@Composable
fun LiquidGlassCard(
    modifier: Modifier = Modifier,
    shape: Shape? = null,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    solidColor: Color = MaterialTheme.colorScheme.surface,
    tint: Color = MaterialTheme.colorScheme.primary,
    content: @Composable ColumnScope.() -> Unit
) {
    val appearance = LocalAppearance.current
    val glass = appearance.glassEnabled
    val resolvedShape = shape
        ?: if (glass) LiquidGlassDefaults.GlassShape else LiquidGlassDefaults.SolidShape
    // 暗底上要高一点的白边才看得出来；亮底上太白的边会显得脏，压低。
    val dark = MaterialTheme.colorScheme.isDarkSurface()

    var root = modifier
        .fillMaxWidth()
        .clip(resolvedShape)

    if (!glass) {
        // 退化路径：就是原来的实色卡片，一点光学效果都不加。
        root = root.background(solidColor)
    } else {
        // 只把不透明度按百分比换算成 alpha，不做别的压缩：
        // 用户把滑块拉到 30% 就是想要近乎全透，替他「保底」反而违背他的选择。
        val opacity = appearance.glassOpacity.coerceIn(0, 100) / 100f
        // 左上白 → 中间染色 → 右下白：单向渐变会像塑料，
        // 收尾再补一层白才有玻璃边缘反光的感觉。
        val highlight = Brush.linearGradient(
            listOf(
                Color.White.copy(alpha = 0.18f),
                tint.copy(alpha = 0.12f),
                Color.White.copy(alpha = 0.10f)
            )
        )
        val edge = Color.White.copy(alpha = if (dark) 0.55f else 0.42f)
        root = root
            .background(MaterialTheme.colorScheme.surface.copy(alpha = opacity))
            .background(highlight)
            .border(
                border = BorderStroke(LiquidGlassDefaults.BorderWidth, edge),
                shape = resolvedShape
            )
    }

    Box(modifier = root) {
        Column(modifier = Modifier.padding(contentPadding), content = content)
    }
}

/**
 * 非卡片场景（比如今日页的课程行）想跟着玻璃开关走时用它取底色。
 *
 * 这些地方原来写的是 `background(colorScheme.surface)`，不透明，
 * 会把整页背景图挡死；换成这个函数后，关掉玻璃仍是不透明原样，
 * 开启玻璃则按用户调的百分比变成半透明。
 */
@Composable
fun glassSurfaceColor(fallback: Color = MaterialTheme.colorScheme.surface): Color {
    val appearance = LocalAppearance.current
    return if (appearance.glassEnabled) {
        fallback.copy(alpha = appearance.glassOpacity.coerceIn(0, 100) / 100f)
    } else {
        fallback
    }
}
