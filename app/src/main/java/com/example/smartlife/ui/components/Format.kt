package com.example.smartlife.ui.components

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DAY_NAMES = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

private val SYNC_TIME_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)

/**
 * 固定用 Locale.ROOT 格式化时间。
 *
 * 不能用 String.format("%02d:%02d")：那会跟随系统区域，
 * 在阿拉伯语等区域会得到本地数字，写回数据后 LocalTime.parse 会失败。
 */
private val HHMM_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

/** 1 -> 周一。越界值兜底，避免脏数据崩溃。 */
fun dayName(dayOfWeek: Int): String = DAY_NAMES[(dayOfWeek - 1).coerceIn(0, 6)]

fun LocalTime.toHhmm(): String = format(HHMM_FORMAT)

fun LocalDateTime.toHhmm(): String = format(HHMM_FORMAT)

/** 最后同步时间（毫秒时间戳）。0 表示从未同步。 */
fun formatSyncTime(millis: Long): String {
    if (millis <= 0L) return "从未同步"
    return runCatching {
        LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault())
            .format(SYNC_TIME_FORMAT)
    }.getOrDefault("未知")
}

/**
 * 把周次压成尽量短的写法：连续段折成区间。
 *
 * 不压的话「第 5、6、7、8、9、10、12、14、16、17 周」有二十多个字，
 * 在详情页里会把同一行的其它内容挤得没法看。压缩后同样的信息只占一半宽度。
 */
private fun compressWeeks(weeks: List<Int>): String {
    val sorted = weeks.distinct().sorted()
    val parts = mutableListOf<String>()
    var start = sorted.first()
    var prev = start
    for (week in sorted.drop(1)) {
        if (week == prev + 1) {
            prev = week
            continue
        }
        parts += if (start == prev) "$start" else "$start-$prev"
        start = week
        prev = week
    }
    parts += if (start == prev) "$start" else "$start-$prev"
    return parts.joinToString("、")
}

/**
 * 周次描述：空列表 = 每周都上；其它情况压成区间。
 */
fun weeksText(weeks: List<Int>): String {
    if (weeks.isEmpty()) return "每周"
    return "第 ${compressWeeks(weeks)} 周"
}

/** 一周里所有时段的整体周次范围。 */
fun weekRangeText(weekSets: List<List<Int>>): String {
    // 只要有一段是「每周」，这门课整体就是每周都上，
    // 不能只看是否「全部都空」——那样会漏掉混合情况。
    if (weekSets.any { it.isEmpty() }) return "每周都上"
    val weeks = weekSets.flatten().distinct()
    if (weeks.isEmpty()) return "每周都上"
    return "第 ${compressWeeks(weeks)} 周"
}

/** 今天是哪一天的中文写法，例如 "3 月 2 日 周一"。 */
fun LocalDate.toDateText(): String =
    "${monthValue} 月 ${dayOfMonth} 日 ${dayName(dayOfWeek.value)}"
