package com.example.smartlife.ui.today

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.smartlife.model.AppData
import com.example.smartlife.model.Occurrence
import com.example.smartlife.schedule.ScheduleCalculator
import com.example.smartlife.ui.appearance.LiquidGlassCard
import com.example.smartlife.ui.appearance.glassSurfaceColor
import com.example.smartlife.ui.components.CourseOnColor
import com.example.smartlife.ui.components.InfoCard
import com.example.smartlife.ui.components.TitleBar
import com.example.smartlife.ui.components.courseColorMap
import com.example.smartlife.ui.components.courseColorOf
import com.example.smartlife.ui.components.rememberNow
import com.example.smartlife.ui.components.toHhmm
import com.example.smartlife.ui.theme.LocalAppearance
import java.time.LocalDateTime

/** 今日页：正在上/下一节的大卡片 + 今天的完整课表。 */
@Composable
fun TodayScreen(
    data: AppData,
    isLoggedIn: Boolean,
    onLogin: () -> Unit,
    onOpenCourse: (String) -> Unit,
    onGoSchedule: () -> Unit
) {
    val now = rememberNow()
    val today = now.toLocalDate()

    if (!isLoggedIn) {
        Column(modifier = Modifier.fillMaxSize()) {
            TitleBar(title = "今日")
            Box(modifier = Modifier.padding(16.dp)) {
                InfoCard(
                    title = "还没登录学习通",
                    message = "登录后才能自动获取你的课表和课程。账号密码只在你自己手机上输入，App 不保存明文密码。",
                    actionText = "登录学习通",
                    onAction = onLogin
                )
            }
        }
        return
    }

    val todayOccurrences = ScheduleCalculator.occurrencesForDate(data, today)
    val current = todayOccurrences.firstOrNull { !it.start.isAfter(now) && it.end.isAfter(now) }
    val next = todayOccurrences.firstOrNull { it.start.isAfter(now) }
    // 颜色跟随课程集合，不必每次重组都重算。
    val colorMap = remember(data.courses) { courseColorMap(data.courses.map { it.id }) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                text = "今日 · ${today.monthValue} 月 ${today.dayOfMonth} 日",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
            )
        }

        item {
            HeroCard(
                current = current,
                next = next,
                now = now,
                colorMap = colorMap,
                onOpenCourse = onOpenCourse
            )
        }

        item {
            Text(
                text = "今天的课（${todayOccurrences.size} 节）",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 8.dp)
            )
        }

        if (todayOccurrences.isEmpty()) {
            item {
                if (data.hasTimetable) {
                    InfoCard(
                        title = "今天没有课",
                        message = "这一天空着，可以拿来看书、补作业，或者——先吃碗白米饭。",
                        actionText = "看看本周课表",
                        onAction = onGoSchedule
                    )
                } else {
                    InfoCard(
                        title = "还没有课表",
                        message = "去课表页点右上角的「同步」，从学习通抓取本学期课表。",
                        actionText = "去课表页",
                        onAction = onGoSchedule
                    )
                }
            }
        } else {
            items(items = todayOccurrences, key = { "${it.session.key}@${it.date}" }) { occurrence ->
                TodayCourseRow(
                    occurrence = occurrence,
                    now = now,
                    color = courseColorOf(colorMap, occurrence.session.courseId),
                    onOpenCourse = onOpenCourse
                )
            }
        }
    }
}

/** 上半部分的大卡片：正在上课 / 下一节 / 今天已结束。 */
@Composable
private fun HeroCard(
    current: Occurrence?,
    next: Occurrence?,
    now: LocalDateTime,
    colorMap: Map<String, Color>,
    onOpenCourse: (String) -> Unit
) {
    if (current != null) {
        val lead = "正在上"
        val color = courseColorOf(colorMap, current.session.courseId)
        HeroLayout(
            tag = lead,
            title = current.courseName,
            subtitle = buildString {
                val campus = current.session.campus
                if (!campus.isNullOrBlank()) {
                    append(campus)
                    append(" · ")
                }
                if (current.location.isNotBlank()) append(current.location)
                if (isNotEmpty()) append(" · ")
                append("到 ${current.end.toHhmm()}")
            },
            accent = color,
            footer = "还剩 ${countdownText(now, current.end)}",
            onClick = { onOpenCourse(current.session.courseId) }
        )
        return
    }

    if (next != null) {
        val color = courseColorOf(colorMap, next.session.courseId)
        HeroLayout(
            tag = "下一节",
            title = next.courseName,
            subtitle = buildString {
                append(next.start.toHhmm())
                val campus = next.session.campus
                if (!campus.isNullOrBlank()) {
                    append(" · ")
                    append(campus)
                }
                if (next.location.isNotBlank()) {
                    append(" · ")
                    append(next.location)
                }
            },
            accent = color,
            footer = ScheduleCalculator.formatCountdown(now, next.start),
            onClick = { onOpenCourse(next.session.courseId) }
        )
        return
    }

    HeroLayout(
        tag = "今天",
        title = "今天的课都上完了",
        subtitle = "剩下的时间属于你自己",
        accent = MaterialTheme.colorScheme.primary,
        footer = null,
        onClick = null
    )
}

@Composable
private fun HeroLayout(
    tag: String,
    title: String,
    subtitle: String,
    accent: Color,
    footer: String?,
    onClick: (() -> Unit)?
) {
    // 这张卡原本是整块课程色（不透明），会把背景图完全挡住，
    // 液态玻璃也就白开了。玻璃态下改成半透明染色 + 左侧色条留住课程配色；
    // 关掉玻璃时仍退回原来的实色卡，外观和 v1.1 完全一致。
    val glass = LocalAppearance.current.glassEnabled
    if (glass) {
        LiquidGlassCard(
            modifier = Modifier.fillMaxWidth(),
            solidColor = accent,
            tint = accent,
            contentPadding = PaddingValues(0.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                    .background(accent.copy(alpha = 0.28f))
                    .padding(20.dp)
            ) {
                HeroTexts(tag, title, subtitle, footer)
            }
        }
        return
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = accent)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(20.dp)
        ) {
            HeroTexts(tag, title, subtitle, footer)
        }
    }
}

/** Hero 卡的文案部分。玻璃态与实色态共用，避免两处文案写歪。 */
@Composable
private fun HeroTexts(tag: String, title: String, subtitle: String, footer: String?) {
    Text(
        text = tag,
        style = MaterialTheme.typography.labelLarge,
        color = CourseOnColor.copy(alpha = 0.9f)
    )
    Spacer(Modifier.height(6.dp))
    Text(
        text = title,
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.SemiBold,
        color = CourseOnColor
    )
    Spacer(Modifier.height(4.dp))
    Text(
        text = subtitle,
        style = MaterialTheme.typography.bodyMedium,
        color = CourseOnColor.copy(alpha = 0.9f)
    )
    if (footer != null) {
        Spacer(Modifier.height(10.dp))
        Text(
            text = footer,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
            color = CourseOnColor
        )
    }
}

/** 今天课程列表的一行。已结束的整行弱化。 */
@Composable
private fun TodayCourseRow(
    occurrence: Occurrence,
    now: LocalDateTime,
    color: Color,
    onOpenCourse: (String) -> Unit
) {
    val finished = occurrence.end.isBefore(now) || occurrence.end == now
    val ongoing = !occurrence.start.isAfter(now) && occurrence.end.isAfter(now)
    val contentAlpha = if (finished) 0.45f else 1f

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(glassSurfaceColor())
            .clickable { onOpenCourse(occurrence.session.courseId) }
            .padding(vertical = 12.dp, horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 左侧颜色条，和课表里的色块保持同一门课同一颜色。
        Box(
            modifier = Modifier
                .width(4.dp)
                .height(44.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(color.copy(alpha = contentAlpha))
        )
        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = occurrence.courseName,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha)
                )
                if (ongoing) {
                    Spacer(Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(MaterialTheme.colorScheme.primary)
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = "正在上",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                }
            }
            Spacer(Modifier.height(3.dp))
            Text(
                text = buildString {
                    // 校区放在最前面：跑错校区比走错教室更麻烦，扫一眼就能看出来
                    val campus = occurrence.session.campus
                    if (!campus.isNullOrBlank()) {
                        append(campus)
                        append("  ")
                    }
                    if (occurrence.location.isNotBlank()) {
                        append(occurrence.location)
                        append("  ")
                    }
                    if (occurrence.session.teacher.isNotBlank()) {
                        append(occurrence.session.teacher)
                    }
                    if (isEmpty()) append("未填写地点与教师")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha)
            )
        }

        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = occurrence.start.toHhmm(),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha)
            )
            Text(
                text = occurrence.end.toHhmm(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha)
            )
        }
    }
}

/** 「还有 12 分钟」这种短计数文案，用于正在上的课还剩多久。 */
private fun countdownText(from: LocalDateTime, to: LocalDateTime): String {
    val minutes = java.time.temporal.ChronoUnit.MINUTES.between(from, to)
    return when {
        minutes <= 0 -> "不到 1 分钟"
        minutes < 60 -> "$minutes 分钟"
        else -> "${minutes / 60} 小时 ${minutes % 60} 分"
    }
}
