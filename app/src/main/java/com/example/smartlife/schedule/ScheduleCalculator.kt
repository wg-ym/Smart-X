package com.example.smartlife.schedule

import com.example.smartlife.model.AppData
import com.example.smartlife.model.CourseSession
import com.example.smartlife.model.Occurrence
import com.example.smartlife.model.SectionTime
import com.example.smartlife.model.SectionTimes
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/**
 * 纯函数课表计算，不依赖 Android，可以直接在 JVM 单测里跑。
 *
 * 周次约定：[AppData.termStart] 是第 1 周的周一。为 null 时不做周次过滤。
 *
 * 作息约定：每门课通过 [CourseSession.sectionGroupId] 指向自己的作息表，
 * 不同校区上课时间不同就是靠这个分开的。为 null 时用 [AppData.sections]。
 */
object ScheduleCalculator {

    /** 往前找多少天。默认 21 天足够覆盖「下节课」。 */
    const val SEARCH_DAYS = 21

    fun weekOfTerm(data: AppData, date: LocalDate): Int {
        val start = data.termStart ?: return 1
        val mondayOfStart = start.minusDays((start.dayOfWeek.value - 1).toLong())
        val days = ChronoUnit.DAYS.between(mondayOfStart, date)
        if (days < 0) return 0
        return (days / 7).toInt() + 1
    }

    fun isActiveInWeek(session: CourseSession, week: Int): Boolean {
        if (session.weeks.isEmpty()) return true
        return week in session.weeks
    }

    /**
     * 整个课表要用多少节课高的网格。
     *
     * 多校区时每套作息节数可能不同（比如本部 12 节、分校区 10 节），
     * 取所有作息表里最多的那套，否则节次大的课会被截断在网格外。
     */
    fun gridSectionCount(data: AppData): Int {
        val all = data.allSectionGroups().map { SectionTimes.normalize(it.sections).size }
        val maxUsed = data.sessions.maxOfOrNull { it.endSection } ?: 0
        val groupMax = all.maxOrNull() ?: SectionTimes.DEFAULT.size
        return maxOf(groupMax, maxUsed).coerceIn(1, SectionTimes.MAX_SECTIONS)
    }

    /**
     * 「主用作息」：用得最多的一套，网格左侧的时间列显示它。
     * 其它作息上的课会在自己的色块里显示真实时间，不会被主用作息的时间误导。
     */
    fun primaryGroupId(data: AppData): String? {
        if (data.sectionGroups.isEmpty()) return null
        val counts = data.sessions.groupingBy { it.sectionGroupId }.eachCount()
        val best = counts.entries.maxByOrNull { it.value }?.key
        return best ?: SectionTimes.DEFAULT_GROUP_ID
    }

    /** 某门课真正的上下课时间（按它自己的作息表算）。 */
    fun sectionTimeOf(data: AppData, session: CourseSession, section: Int): SectionTime {
        val sections = data.sectionsFor(session)
        return sections[(section - 1).coerceIn(0, sections.lastIndex)]
    }

    /** 某一天的所有课，按节次排序。 */
    fun occurrencesForDate(data: AppData, date: LocalDate): List<Occurrence> {
        val week = weekOfTerm(data, date)
        return data.sessions
            .asSequence()
            .filter { it.dayOfWeek == date.dayOfWeek.value }
            .filter { data.termStart == null || isActiveInWeek(it, week) }
            .map { session ->
                val sections = data.sectionsFor(session)
                Occurrence(
                    session = session,
                    date = date,
                    start = LocalDateTime.of(
                        date,
                        SectionTimes.startOf(sections, session.startSection)
                    ),
                    end = LocalDateTime.of(
                        date,
                        SectionTimes.endOf(sections, session.endSection)
                    )
                )
            }
            .sortedWith(compareBy({ it.start }, { it.session.startSection }))
            .toList()
    }

    /** [from] 之后（含正在上的课）按时间排好的课，最多 [limit] 条。 */
    fun upcoming(data: AppData, from: LocalDateTime, limit: Int = 20): List<Occurrence> {
        val result = ArrayList<Occurrence>()
        var day = from.toLocalDate()
        val lastDay = day.plusDays(SEARCH_DAYS.toLong())
        while (!day.isAfter(lastDay) && result.size < limit) {
            for (occurrence in occurrencesForDate(data, day)) {
                if (!occurrence.end.isBefore(from)) {
                    result.add(occurrence)
                    if (result.size >= limit) break
                }
            }
            day = day.plusDays(1)
        }
        return result.sortedBy { it.start }
    }

    /** 下一节还没开始的课。正在上的课不算。 */
    fun nextOccurrence(data: AppData, from: LocalDateTime): Occurrence? =
        upcoming(data, from, limit = 50).firstOrNull { it.start.isAfter(from) }

    /** 现在正在上的课。 */
    fun currentOccurrence(data: AppData, from: LocalDateTime): Occurrence? =
        upcoming(data, from, limit = 5).firstOrNull { !it.start.isAfter(from) && it.end.isAfter(from) }

    fun occurrencesBetween(
        data: AppData,
        from: LocalDateTime,
        to: LocalDateTime
    ): List<Occurrence> {
        val result = ArrayList<Occurrence>()
        var day = from.toLocalDate()
        while (!day.isAfter(to.toLocalDate())) {
            for (occurrence in occurrencesForDate(data, day)) {
                if (!occurrence.start.isBefore(from) && !occurrence.start.isAfter(to)) {
                    result.add(occurrence)
                }
            }
            day = day.plusDays(1)
        }
        return result.sortedBy { it.start }
    }

    /** 一整个自然周的每天课程，键是 1..7。 */
    fun weekOccurrences(data: AppData, monday: LocalDate): Map<Int, List<Occurrence>> {
        val base = monday.minusDays((monday.dayOfWeek.value - 1).toLong())
        return (1..7).associateWith { offset ->
            occurrencesForDate(data, base.plusDays((offset - 1).toLong()))
        }
    }

    /** "还有 2 小时 15 分" 这样的相对时间描述。 */
    fun formatCountdown(from: LocalDateTime, target: LocalDateTime): String {
        val minutes = ChronoUnit.MINUTES.between(from, target)
        if (minutes < 0) return "已开始"
        if (minutes < 60) return "${minutes} 分钟后"
        val hours = minutes / 60
        val rest = minutes % 60
        if (hours < 24) {
            return if (rest == 0L) "${hours} 小时后" else "${hours} 小时 ${rest} 分后"
        }
        val days = hours / 24
        val restHours = hours % 24
        return if (restHours == 0L) "${days} 天后" else "${days} 天 ${restHours} 小时后"
    }
}
