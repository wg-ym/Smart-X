package com.example.smartlife.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.smartlife.model.AppData
import com.example.smartlife.model.CourseSession
import com.example.smartlife.schedule.ScheduleCalculator
import com.example.smartlife.ui.components.CourseOnColor
import com.example.smartlife.ui.components.InfoCard
import com.example.smartlife.ui.components.LabeledRow
import com.example.smartlife.ui.components.LeadMinuteChips
import com.example.smartlife.ui.components.SectionCard
import com.example.smartlife.ui.components.TitleBar
import com.example.smartlife.ui.components.courseColorMap
import com.example.smartlife.ui.components.courseColorOf
import com.example.smartlife.ui.components.dayName
import com.example.smartlife.ui.components.leadMinutesText
import com.example.smartlife.ui.components.rememberNow
import com.example.smartlife.ui.components.toHhmm
import com.example.smartlife.ui.components.weekRangeText
import com.example.smartlife.ui.components.weeksText

/**
 * 课程详情：课程信息 + 本周/全部上课时间 + 这门课独立的提醒提前量。
 *
 * 提前量写进 ReminderSettings.perCourseLeadMinutes，改完立刻重排提醒，
 * 不依赖用户回设置页再点一次保存。
 */
@Composable
fun CourseDetailScreen(
    courseId: String,
    data: AppData,
    onBack: () -> Unit,
    onChangeLeadMinutes: (String, Int?) -> Unit
) {
    val sessions = remember(data, courseId) {
        data.sessions.filter { it.courseId == courseId }.sortedWith(
            compareBy({ it.dayOfWeek }, { it.startSection })
        )
    }
    val course = remember(data, courseId) { data.courses.firstOrNull { it.id == courseId } }
    val colorMap = remember(data) { courseColorMap(data.courses.map { it.id }) }
    val color = courseColorOf(colorMap, courseId)

    val courseName = course?.name
        ?: sessions.firstOrNull()?.courseName
        ?: "课程"
    val teacher = course?.teacher?.takeIf { it.isNotBlank() }
        ?: sessions.firstOrNull()?.teacher.orEmpty()

    // 用每分钟刷新一次的时钟驱动「当前周次」和倒计时，避免停留在详情页时信息变旧。
    val now = rememberNow()
    val currentWeek = ScheduleCalculator.weekOfTerm(data, now.toLocalDate())
    val thisWeekSessions = if (currentWeek <= 0) emptyList()
    else sessions.filter { ScheduleCalculator.isActiveInWeek(it, currentWeek) }

    val totalCount = sessions.size
    val weekRange = remember(sessions) { weekRangeText(sessions.map { it.weeks }) }
    val perCourseLead = data.reminder.perCourseLeadMinutes[courseId]

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 16.dp, end = 16.dp, top = 0.dp, bottom = 32.dp
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            // 详情页是全屏覆盖、不经过 Scaffold，必须自己避让状态栏，
            // 否则「返回」「课程详情」会被系统通知栏压住。
            TitleBar(title = "课程详情", onBack = onBack, statusBarInset = true)
        }

        // 课程头部：颜色块 + 名称 + 教师地点。
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .width(6.dp)
                        .height(48.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(color)
                )
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(
                        text = courseName,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    val sub = buildString {
                        if (teacher.isNotBlank()) append(teacher)
                        val locations = sessions.mapNotNull { it.location.takeIf { l -> l.isNotBlank() } }
                            .distinct()
                        if (locations.isNotEmpty()) {
                            if (isNotEmpty()) append(" · ")
                            append(locations.joinToString(" / "))
                        }
                    }
                    if (sub.isNotBlank()) {
                        Text(
                            text = sub,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // 统计信息。
        item {
            SectionCard(title = "课程概况") {
                // 校区单独一行：多校区学校靠它区分上课地点，
                // 而且每套作息是按校区走的，不写出来用户不知道自己在看哪一套时间。
                val campuses = sessions.mapNotNull { it.campus?.takeIf { c -> c.isNotBlank() } }
                    .distinct()
                if (campuses.isNotEmpty()) {
                    LabeledRow(label = "校区", value = campuses.joinToString(" / "))
                }
                LabeledRow(label = "课程教师", value = teacher.ifBlank { "未填写" })
                LabeledRow(
                    label = "上课地点",
                    value = sessions.mapNotNull { it.location.takeIf { l -> l.isNotBlank() } }
                        .distinct()
                        .joinToString(" / ")
                        .ifBlank { "未填写" }
                )
                LabeledRow(label = "每周节次", value = "共 $totalCount 段")
                LabeledRow(label = "覆盖周次", value = weekRange)
                LabeledRow(
                    label = "当前周次",
                    value = if (currentWeek <= 0) "学期未开始" else "第 $currentWeek 周"
                )
            }
        }

        // 本周上课时间。
        item {
            SectionCard(title = "本周上课时间") {
                if (thisWeekSessions.isEmpty()) {
                    Text(
                        text = "这门课本周不上。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    thisWeekSessions.forEachIndexed { index, session ->
                        if (index > 0) {
                            Spacer(Modifier.height(8.dp))
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Spacer(Modifier.height(8.dp))
                        }
                        SessionLine(session = session, data = data)
                    }
                }
            }
        }

        // 全部上课时段。
        item {
            SectionCard(title = "全部上课时间") {
                sessions.forEachIndexed { index, session ->
                    if (index > 0) {
                        Spacer(Modifier.height(8.dp))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Spacer(Modifier.height(8.dp))
                    }
                    SessionLine(session = session, data = data)
                }
            }
        }

        // 独立提醒设置。
        item {
            SectionCard(title = "这门课的提醒") {
                Text(
                    text = if (perCourseLead == null) {
                        "当前跟随全局默认：${leadMinutesText(data.reminder.defaultLeadMinutes)}。"
                    } else {
                        "当前单独设置：${leadMinutesText(perCourseLead)}。"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                LeadMinuteChips(
                    selected = perCourseLead,
                    defaultMinutes = data.reminder.defaultLeadMinutes,
                    onSelect = { minutes -> onChangeLeadMinutes(courseId, minutes) }
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (data.reminder.enabled) {
                        "提醒总开关已开启，改动会立刻生效。"
                    } else {
                        "提醒总开关已关闭，这里的选择暂时不会触发提醒。可在设置页打开。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // 这门课未来几节课。
        item {
            // 依赖 now：时钟每分钟变一次，倒计时和列表会跟着刷新。
            val upcoming = remember(data, courseId, now) {
                ScheduleCalculator.upcoming(data, now, limit = 60)
                    .filter { it.session.courseId == courseId }
                    .take(5)
            }
            if (upcoming.isNotEmpty()) {
                SectionCard(title = "接下来 5 节课") {
                    upcoming.forEachIndexed { index, occurrence ->
                        if (index > 0) {
                            Spacer(Modifier.height(8.dp))
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Spacer(Modifier.height(8.dp))
                        }
                        Row(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${occurrence.date.monthValue} 月 ${occurrence.date.dayOfMonth} 日 " +
                                        dayName(occurrence.date.dayOfWeek.value),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "${occurrence.start.toLocalTime().toHhmm()} - " +
                                        occurrence.end.toLocalTime().toHhmm(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = ScheduleCalculator.formatCountdown(now, occurrence.start),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }

        if (sessions.isEmpty()) {
            item {
                InfoCard(
                    title = "找不到这门课的时段",
                    message = "课表里没有这门课的上课记录，可能是同步后又变了。回课表页重新同步一次试试。"
                )
            }
        }
    }
}

/**
 * 一段上课时间：周几 + 第几节 + 具体起止。
 *
 * 起止时间取自这条时段自己的作息表（多校区时各校区不同），
 * 不用全局 sections —— 否则改了某个校区的作息，这里的显示不会跟着变。
 */
@Composable
private fun SessionLine(session: CourseSession, data: AppData) {
    val totalSections = remember(data, session) { data.sectionsFor(session).size }
    val startTime = ScheduleCalculator.sectionTimeOf(data, session, session.startSection).startTime
    val endTime = ScheduleCalculator.sectionTimeOf(data, session, session.endSection).endTime
    // 周次串可能很长（体育课的「第 5、6、7…17 周」有十几项）。
    // 早先把它放在 Row 右侧且不加宽度约束，它会抢走几乎全部宽度，
    // 把左边压成逐字换行的一列；现在改成独占一行、可换行、右侧对齐。
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "${dayName(session.dayOfWeek)} · 第 ${session.startSection}" +
                if (session.endSection > session.startSection) "-${session.endSection} 节"
                else " 节",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = "${startTime.toHhmm()} - ${endTime.toHhmm()}" +
                if (session.location.isNotBlank()) " · ${session.location}" else "",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        // 多校区时让学生一眼看清这段用的是哪套作息，否则两套时间表混排时会很困惑。
        val groupName = groupLabelOf(data, session.sectionGroupId, totalSections)
        if (groupName != null) {
            Text(
                text = groupName,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
            )
        }
        Text(
            text = weeksText(session.weeks),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            textAlign = TextAlign.End
        )
    }
}

/**
 * 这段课用的作息名。只有存在多套作息时才返回，单套作息返回 null（不显示噪音）。
 */
private fun groupLabelOf(data: AppData, groupId: String?, totalSections: Int): String? {
    if (data.sectionGroups.isEmpty()) return null
    val group = data.allSectionGroups().firstOrNull { it.id == groupId }
        ?: return "作息：默认（共 $totalSections 节）"
    return "作息：${group.name}（共 ${group.sections.size} 节）"
}
