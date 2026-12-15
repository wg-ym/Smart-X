package com.example.smartlife.ui.components

import androidx.compose.ui.graphics.Color
import com.example.smartlife.ui.theme.CoralAccent
import com.example.smartlife.ui.theme.DeepSeaBlue50
import com.example.smartlife.ui.theme.KelpGreen
import com.example.smartlife.ui.theme.WhaleCyan40

/**
 * 课程色块配色盘：深海蓝 / 鲸青 / 海带绿 / 珊瑚橙及其深浅变体。
 * 只取品牌色相，避免出现与主题无关的杂色。
 */
private val COURSE_PALETTE: List<Color> = listOf(
    DeepSeaBlue50,
    WhaleCyan40,
    KelpGreen,
    CoralAccent,
    Color(0xFF21689F),
    Color(0xFF2A9CC0),
    Color(0xFF2F8F73),
    Color(0xFFE0724F)
)

/** 色块上的文字统一用白色，几个品牌色在亮/暗主题下对比度都够。 */
val CourseOnColor: Color = Color.White

/**
 * 由全部 courseId 生成一份稳定的 id -> 颜色 映射。
 *
 * 用「排序后的下标」而不是 hash：相邻课程颜色必然不同，课表看起来才像一张真课表；
 * 同时同一 courseId 在任何页面、任何同步前后都拿到同一个颜色。
 */
fun courseColorMap(courseIds: Collection<String>): Map<String, Color> {
    val ordered = courseIds.filter { it.isNotEmpty() }.distinct().sorted()
    if (ordered.isEmpty()) return emptyMap()
    return ordered.withIndex().associate { (index, id) ->
        id to COURSE_PALETTE[index % COURSE_PALETTE.size]
    }
}

/** 取某门课的颜色；映射里没有时回退到第一个品牌色。 */
fun courseColorOf(colorMap: Map<String, Color>, courseId: String): Color =
    colorMap[courseId] ?: COURSE_PALETTE[0]
