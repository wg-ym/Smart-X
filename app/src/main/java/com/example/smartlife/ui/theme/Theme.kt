package com.example.smartlife.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.example.smartlife.model.AppearanceSettings

/** 亮色：浪花白底 + 深海蓝主色 */
private val LightColors = lightColorScheme(
    primary = DeepSeaBlue40,
    onPrimary = Color.White,
    primaryContainer = FoamWhiteDim,
    onPrimaryContainer = DeepSeaBlue20,
    secondary = WhaleCyan40,
    onSecondary = Color.White,
    secondaryContainer = WhaleCyan80,
    onSecondaryContainer = WhaleCyan20,
    tertiary = KelpGreen,
    onTertiary = Color.White,
    background = FoamWhite,
    onBackground = SeaInk,
    surface = Color.White,
    onSurface = SeaInk,
    surfaceVariant = FoamWhiteDim,
    onSurfaceVariant = SeaInkSoft,
    outline = Color(0xFF7A93A8),
    error = CoralAccent,
    onError = Color.White
)

/** 暗色：深海蓝底 */
private val DarkColors = darkColorScheme(
    primary = WhaleCyan80,
    onPrimary = DeepSeaBlue20,
    primaryContainer = DeepSeaBlue60,
    onPrimaryContainer = WhaleCyan80,
    secondary = WhaleCyan60,
    onSecondary = DeepSeaBlue20,
    secondaryContainer = WhaleCyan20,
    onSecondaryContainer = WhaleCyan80,
    tertiary = KelpGreen,
    onTertiary = Color.White,
    background = SeaInk,
    onBackground = FoamWhiteDim,
    surface = SeaInkSoft,
    onSurface = FoamWhiteDim,
    surfaceVariant = DeepSeaBlue30,
    onSurfaceVariant = FoamWhiteDim,
    outline = Color(0xFF5D7C93),
    error = CoralAccent,
    onError = SeaInk
)

/**
 * 按用户选的主题色生成一整套配色。
 *
 * 只换「强调色系」，背景/表面/错误色仍沿用品牌色：
 * 整屏底色跟着变会让课表格子和卡片的分层全部失效，
 * 而课表颜色的可读性是这个 App 的核心。
 *
 * 亮色方案把主色压暗、暗色方案把主色提亮，原因是同一种色相
 * 在两种底色上的对比度需求相反：深色主色放在深海底色上会糊掉，
 * 浅色主色放在浪花白上会糊掉。这与品牌原有的
 * （亮色 DeepSeaBlue / 暗色 WhaleCyan80）设计一致。
 */
internal fun accentColorScheme(accent: Color, dark: Boolean): ColorScheme {
    val hsl = accent.toHsl()
    val accentLightness = hsl[2]
    val accentSaturation = hsl[1]
    val brand = if (dark) DarkColors else LightColors

    val primary = if (dark) {
        accent.withLightness(maxOf(accentLightness, 0.70f))
    } else {
        accent.withLightness(minOf(accentLightness, 0.42f))
    }
    // 辅助色：色相回转一点，保持「同一片海水」的家族感，
    // 而不是随便再挑一个撞色。
    val secondary = if (dark) {
        accent.rotateHue(-22f).withLightness(maxOf(accentLightness + 0.22f, 0.76f))
    } else {
        accent.rotateHue(-22f).withLightness(minOf(accentLightness + 0.08f, 0.48f))
    }
    val tertiary = if (dark) {
        accent.rotateHue(140f).withLightness(0.70f)
    } else {
        accent.rotateHue(140f).withLightness(0.38f)
    }

    val primaryContainer: Color
    val onPrimaryContainer: Color
    val secondaryContainer: Color
    val onSecondaryContainer: Color
    if (dark) {
        primaryContainer = accent.withLightness(0.34f).scaleSaturation(maxOf(accentSaturation, 0.35f))
        onPrimaryContainer = primary
        secondaryContainer = secondary.withLightness(0.32f)
        onSecondaryContainer = secondary
    } else {
        // 容器色往白里调，而不是往黑里调：亮色卡片用淡色块当底才不脏。
        primaryContainer = mix(accent, Color.White, 0.80f)
        onPrimaryContainer = accent.withLightness(0.22f)
        secondaryContainer = mix(secondary, Color.White, 0.78f)
        onSecondaryContainer = secondary.withLightness(0.22f)
    }

    return brand.copy(
        primary = primary,
        onPrimary = contrastOn(primary),
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        secondary = secondary,
        onSecondary = contrastOn(secondary),
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = onSecondaryContainer,
        tertiary = tertiary,
        onTertiary = contrastOn(tertiary)
    )
}

/** "system" 跟随系统，其余按用户明示的选择。 */
@Composable
fun resolveDarkAppearance(appearance: AppearanceSettings): Boolean =
    when (appearance.darkMode) {
        AppearanceSettings.DARK_MODE_LIGHT -> false
        AppearanceSettings.DARK_MODE_DARK -> true
        else -> isSystemInDarkTheme()
    }

/**
 * 带外观设置的入口。
 *
 * 除了切换配色，还必须把 [appearance] 本身放进 CompositionLocal：
 * 液态玻璃卡片（[com.example.smartlife.ui.appearance.LiquidGlassCard]）要读
 * glassEnabled / glassOpacity，而它出现在 InfoCard / SectionCard 里——
 * 那些组件的签名被要求保持不变，只能靠 CompositionLocal 传下去。
 */
@Composable
fun SmartLifeTheme(
    appearance: AppearanceSettings,
    content: @Composable () -> Unit
) {
    val dark = resolveDarkAppearance(appearance)
    val colorScheme = accentColorScheme(Color(appearance.effectiveAccent), dark)
    CompositionLocalProvider(LocalAppearance provides appearance) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            content = content
        )
    }
}

/**
 * 旧签名，保留给还没有接上外观设置的地方（登录页等）。
 *
 * 用默认的 [AppearanceSettings] 而不是「关掉玻璃」：这样即使某处忘了改，
 * 界面风格也和设置页一致，不会一半玻璃一半实色。
 * 想回到 v1.1 的实色卡片，把 glassEnabled 设成 false 即可。
 */
@Composable
fun SmartLifeTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    // 固定品牌色：关闭动态取色，避免系统壁纸色覆盖深海蓝主题。
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColors else LightColors
    CompositionLocalProvider(LocalAppearance provides AppearanceSettings()) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            content = content
        )
    }
}

/** 供背景层判断该用海水深色渐变还是浅色渐变。 */
internal fun ColorScheme.isDarkSurface(): Boolean = background.luminance() < 0.5f
