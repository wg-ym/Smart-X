package com.example.smartlife.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** 提前量可选项（分钟）。0 表示「上课那一刻提醒」。 */
val LEAD_MINUTE_OPTIONS: List<Int> = listOf(0, 5, 10, 15, 20, 30, 45, 60)

/** 提前量文案。 */
fun leadMinutesText(minutes: Int): String =
    if (minutes <= 0) "上课时提醒" else "提前 $minutes 分钟"

/** 紧凑版提前量文案，chip 里用。 */
fun leadMinutesShort(minutes: Int): String =
    if (minutes <= 0) "0" else "$minutes"

/**
 * 一行可横向滚动的提前量 chip。
 *
 * @param selected 当前生效的分钟数；null 表示「跟随全局默认」
 * @param defaultMinutes 全局默认值，用于展示「默认」chip 的具体数字
 * @param allowDefault 是否显示「跟随默认」这个额外选项
 */
@Composable
fun LeadMinuteChips(
    selected: Int?,
    defaultMinutes: Int,
    onSelect: (Int?) -> Unit,
    modifier: Modifier = Modifier,
    allowDefault: Boolean = true
) {
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState())
    ) {
        if (allowDefault) {
            FilterChip(
                selected = selected == null,
                onClick = { onSelect(null) },
                label = { Text("默认 ${leadMinutesShort(defaultMinutes)}") },
                modifier = Modifier.padding(end = 8.dp)
            )
        }
        LEAD_MINUTE_OPTIONS.forEachIndexed { index, minutes ->
            FilterChip(
                selected = selected == minutes,
                onClick = { onSelect(minutes) },
                label = { Text(leadMinutesShort(minutes)) },
                modifier = Modifier.padding(
                    end = if (index == LEAD_MINUTE_OPTIONS.lastIndex) 0.dp else 8.dp
                )
            )
        }
    }
}
