package com.example.smartlife.ui.todo

import com.example.smartlife.model.TodoTask
import com.example.smartlife.ui.components.toHhmm
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * 宽松解析用户手输的 HH:mm，接受 8:30 / 08:30 / 0830 三种写法。
 *
 * 补零是手写的（`padStart(5, '0')`），不用 `"%02d:%02d".format(...)`：
 * String.format 跟随系统 Locale，阿拉伯语等环境会写出非 ASCII 数字，
 * 那样的字符串再喂给 LocalTime.parse 就会解析失败。
 *
 * 解析不出来返回 null 而不是抛异常，由调用方决定怎么提示。
 */
internal fun parseHhmm(raw: String): LocalTime? {
    val text = raw.trim()
    if (text.isEmpty()) return null
    val normalized = when {
        text.contains(":") -> {
            val parts = text.split(":")
            if (parts.size != 2) return null
            val hour = parts[0].trim().toIntOrNull() ?: return null
            val minute = parts[1].trim().toIntOrNull() ?: return null
            "$hour:$minute"
        }

        text.length == 4 && text.all { it.isDigit() } ->
            "${text.substring(0, 2)}:${text.substring(2)}"

        else -> return null
    }.padStart(5, '0')
    return runCatching { LocalTime.parse(normalized) }.getOrNull()
}

/**
 * 到期时间的短文案。
 *
 * 今天/明天/昨天用相对说法：列表里绝大多数待办就在这一两天，
 * 写「12 月 12 日 09:00」还得让用户先对一下今天几号。
 */
internal fun dueText(due: LocalDateTime, today: LocalDate): String {
    val date = due.toLocalDate()
    val time = due.toHhmm()
    return when (date) {
        today -> "今天 $time"
        today.plusDays(1) -> "明天 $time"
        today.minusDays(1) -> "昨天 $time"
        else -> "${date.monthValue} 月 ${date.dayOfMonth} 日 $time"
    }
}

/** 提醒提前量文案。[TodoTask.REMIND_NONE] 是「不提醒」，0 是「到点提醒」。 */
internal fun leadText(minutes: Int): String = when {
    minutes == TodoTask.REMIND_NONE -> "不提醒"
    minutes <= 0 -> "到点提醒"
    else -> "提前 $minutes 分钟提醒"
}
