package com.example.smartlife.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

/**
 * HSL 色彩工具。
 *
 * 自己算而不是引第三方调色库：只有「主色 → 一整套配色」和
 * 设置页那两个色相/饱和度滑块要用，几行数学就够了，不值得多一个依赖。
 * 全部按 0..360 / 0..1 的浮点区间工作，最终由 Compose 的 Color 承载。
 */

/** 把颜色拆成 色相(0..360) / 饱和度(0..1) / 亮度(0..1)。 */
internal fun Color.toHsl(): FloatArray {
    val r = red
    val g = green
    val b = blue
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val lightness = (max + min) / 2f
    if (max == min) return floatArrayOf(0f, 0f, lightness)
    val delta = max - min
    val saturation = if (lightness > 0.5f) {
        delta / (2f - max - min)
    } else {
        delta / (max + min)
    }
    val hue = when (max) {
        r -> (g - b) / delta + if (g < b) 6f else 0f
        g -> (b - r) / delta + 2f
        else -> (r - g) / delta + 4f
    } * 60f
    return floatArrayOf(hue % 360f, saturation, lightness)
}

/** 由色相/饱和度/亮度还原颜色。越界值一律夹紧，滑块传来的脏值不会变成非法颜色。 */
internal fun hslColor(
    hue: Float,
    saturation: Float,
    lightness: Float,
    alpha: Float = 1f
): Color {
    val h = ((hue % 360f) + 360f) % 360f / 360f
    val s = saturation.coerceIn(0f, 1f)
    val l = lightness.coerceIn(0f, 1f)
    if (s == 0f) return Color(l, l, l, alpha)
    val q = if (l < 0.5f) l * (1f + s) else l + s - l * s
    val p = 2f * l - q
    return Color(
        hueToRgb(p, q, h + 1f / 3f),
        hueToRgb(p, q, h),
        hueToRgb(p, q, h - 1f / 3f),
        alpha
    )
}

private fun hueToRgb(p: Float, q: Float, raw: Float): Float {
    var t = raw
    if (t < 0f) t += 1f
    if (t > 1f) t -= 1f
    return when {
        t < 1f / 6f -> p + (q - p) * 6f * t
        t < 1f / 2f -> q
        t < 2f / 3f -> p + (q - p) * (2f / 3f - t) * 6f
        else -> p
    }
}

/** 线性混合：amount=0 取 base，=1 取 other。两端都保留不透明。 */
internal fun mix(base: Color, other: Color, amount: Float): Color {
    val a = amount.coerceIn(0f, 1f)
    return Color(
        red = base.red + (other.red - base.red) * a,
        green = base.green + (other.green - base.green) * a,
        blue = base.blue + (other.blue - base.blue) * a,
        alpha = 1f
    )
}

/** 保持色相与饱和度，只换亮度。暗色方案靠它把深色主色提亮成可读的强调色。 */
internal fun Color.withLightness(lightness: Float): Color {
    val hsl = toHsl()
    return hslColor(hsl[0], hsl[1], lightness)
}

/** 保持色相与亮度附近的关系，把饱和度缩放到 [scale] 倍。 */
internal fun Color.scaleSaturation(scale: Float): Color {
    val hsl = toHsl()
    return hslColor(hsl[0], hsl[1] * scale, hsl[2])
}

/** 色相旋转，用来给「只有主色可用」的场景凑一个同族的辅助色。 */
internal fun Color.rotateHue(degrees: Float): Color {
    val hsl = toHsl()
    return hslColor(hsl[0] + degrees, hsl[1], hsl[2])
}

/**
 * 压在 [background] 上该用深色还是浅色文字。
 *
 * 用相对亮度判断而不是写死白色：用户可以把主色调到很亮的黄/青色，
 * 白字会糊成一片。
 */
internal fun contrastOn(background: Color): Color =
    if (background.luminance() > 0.55f) SeaInk else Color.White
