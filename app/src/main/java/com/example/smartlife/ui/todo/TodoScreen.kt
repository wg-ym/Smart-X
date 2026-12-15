package com.example.smartlife.ui.todo

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.example.smartlife.model.AppData
import com.example.smartlife.model.Occurrence
import com.example.smartlife.model.TodoTask
import com.example.smartlife.schedule.ScheduleCalculator
import com.example.smartlife.ui.appearance.LiquidGlassCard
import com.example.smartlife.ui.appearance.glassSurfaceColor
import com.example.smartlife.ui.components.CourseOnColor
import com.example.smartlife.ui.components.InfoCard
import com.example.smartlife.ui.components.TitleBar
import com.example.smartlife.ui.components.courseColorMap
import com.example.smartlife.ui.components.courseColorOf
import com.example.smartlife.ui.components.dayName
import com.example.smartlife.ui.components.toHhmm
import com.example.smartlife.ui.theme.LocalAppearance
import java.time.LocalDateTime

/**
 * 待办页：今天要上的课 + 自己建的任务。
 *
 * 这两个东西本来就在同一屏里互相参照（「上午有两节课，那下午三点提醒我交作业」），
 * 所以合成一页而不是拆成两个 tab。上半部分课程只读，下半部分待办可增删。
 *
 * [now] 由调用方传：本页只读时间，不自己起时钟，避免和 AppRoot 的时钟对不上。
 */
@Composable
fun TodoScreen(
    data: AppData,
    isLoggedIn: Boolean,
    now: LocalDateTime,
    onLogin: () -> Unit,
    onOpenCourse: (String) -> Unit,
    onGoSchedule: () -> Unit,
    actions: TodoActions
) {
    val today = now.toLocalDate()

    if (!isLoggedIn) {
        Column(modifier = Modifier.fillMaxSize()) {
            TitleBar(title = "待办")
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

    // 编辑中的待办 id 用空串表示「新建」。这里只能放简单类型：
    // rememberSaveable 存不下 TodoTask 这种自定义 data class。
    var editorOpen by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf("") }
    var pendingDeleteId by rememberSaveable { mutableStateOf("") }
    var confirmClearDone by rememberSaveable { mutableStateOf(false) }
    var doneExpanded by rememberSaveable { mutableStateOf(false) }

    val todayOccurrences = ScheduleCalculator.occurrencesForDate(data, today)
    val current = todayOccurrences.firstOrNull { !it.start.isAfter(now) && it.end.isAfter(now) }
    val next = todayOccurrences.firstOrNull { it.start.isAfter(now) }
    // 颜色跟随课程集合，不必每次重组都重算。
    val colorMap = remember(data.courses) { courseColorMap(data.courses.map { it.id }) }

    val openTodos = data.openTodos()
    val doneTodos = data.todos
        .filter { it.done }
        .sortedByDescending { it.doneAt ?: 0L }

    val startCreate: () -> Unit = {
        editingId = ""
        editorOpen = true
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            // 底部留出悬浮按钮的位置，否则最后一条待办会被按钮压住点不到。
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                TitleBar(title = "待办")
            }

            item {
                TodayHero(
                    date = today,
                    current = current,
                    next = next,
                    now = now,
                    hasTimetable = data.hasTimetable,
                    colorMap = colorMap,
                    onOpenCourse = onOpenCourse,
                    onGoSchedule = onGoSchedule
                )
            }

            item {
                SectionTitle("今天的课（${todayOccurrences.size} 节）")
            }

            if (todayOccurrences.isEmpty()) {
                item {
                    TextPlate {
                        Text(
                            text = if (data.hasTimetable) {
                                "今天没有课。"
                            } else {
                                "还没有课表，去课表页同步一次就有了。"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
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

            item {
                SectionTitle("待办")
            }

            if (openTodos.isEmpty()) {
                item {
                    TextPlate {
                        Text(
                            text = "还没有待办。点下面的按钮新建一个，可以只当备忘，也可以设置时间让它提醒你。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                items(items = openTodos, key = { "open-${it.id}" }) { task ->
                    TodoRow(
                        task = task,
                        now = now,
                        today = today,
                        onToggle = { actions.onToggleDone(task.id, true) },
                        onOpen = {
                            editingId = task.id
                            editorOpen = true
                        },
                        onDelete = { pendingDeleteId = task.id }
                    )
                }
            }

            if (doneTodos.isNotEmpty()) {
                item {
                    TextPlate(onClick = { doneExpanded = !doneExpanded }) {
                        Text(
                            text = "已完成（${doneTodos.size}）",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (doneExpanded) "收起" else "展开",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                if (doneExpanded) {
                    items(items = doneTodos, key = { "done-${it.id}" }) { task ->
                        DoneTodoRow(
                            task = task,
                            today = today,
                            onToggle = { actions.onToggleDone(task.id, false) },
                            onDelete = { pendingDeleteId = task.id }
                        )
                    }
                    item {
                        TextButton(onClick = { confirmClearDone = true }) {
                            Text("清理已完成")
                        }
                    }
                }
            }
        }

        ExtendedFloatingActionButton(
            onClick = startCreate,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(20.dp)
        ) {
            Text("＋ 新建待办")
        }
    }

    if (editorOpen) {
        val editing = data.todos.firstOrNull { it.id == editingId }
        TodoEditorDialog(
            initial = editing,
            courses = data.courses,
            onDismiss = { editorOpen = false },
            onSave = { task ->
                actions.onSave(task)
                editorOpen = false
            }
        )
    }

    val deleting = data.todos.firstOrNull { it.id == pendingDeleteId }
    if (deleting != null) {
        AlertDialog(
            onDismissRequest = { pendingDeleteId = "" },
            title = { Text("删除待办") },
            text = { Text("「${deleting.title}」删掉后就找不回来了，确定吗？") },
            confirmButton = {
                TextButton(
                    onClick = {
                        actions.onDelete(deleting.id)
                        pendingDeleteId = ""
                    }
                ) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteId = "" }) { Text("取消") }
            }
        )
    }

    if (confirmClearDone) {
        AlertDialog(
            onDismissRequest = { confirmClearDone = false },
            title = { Text("清理已完成") },
            text = { Text("会删掉 ${doneTodos.size} 条已完成的待办，确定吗？") },
            confirmButton = {
                TextButton(
                    onClick = {
                        actions.onClearDone()
                        confirmClearDone = false
                    }
                ) { Text("清理") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearDone = false }) { Text("取消") }
            }
        )
    }
}

/**
 * 直接压在背景图上的文字行需要一块底板。
 *
 * 背景图或 GIF 可能是深色的，而 onSurface 系列是给「纯色 surface 底」设计的深色字，
 * 直接压上去会和背景糊在一起 —— 实测「已完成（1）展开」在深蓝 GIF 上几乎读不出来。
 * 这里复用 [glassSurfaceColor]，跟待办行、课程行保持同一套观感，
 * 关掉液态玻璃时它退化回不透明 surface，文字对比度也就回到旧版水平。
 */
@Composable
private fun TextPlate(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(glassSurfaceColor())
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

@Composable
private fun SectionTitle(text: String) {
    TextPlate(modifier = Modifier.padding(top = 4.dp)) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
    }
}

/**
 * 顶部「今天」概览卡。
 *
 * 样式跟今日页那张 Hero 卡一致（玻璃态下半透明染色而不是整块实色），
 * 这样从底部 tab 切来切去视觉上是同一个东西。
 */
@Composable
private fun TodayHero(
    date: java.time.LocalDate,
    current: Occurrence?,
    next: Occurrence?,
    now: LocalDateTime,
    hasTimetable: Boolean,
    colorMap: Map<String, Color>,
    onOpenCourse: (String) -> Unit,
    onGoSchedule: () -> Unit
) {
    val dateText = "今天 · ${date.monthValue} 月 ${date.dayOfMonth} 日 ${dayName(date.dayOfWeek.value)}"

    if (!hasTimetable) {
        HeroLayout(
            tag = dateText,
            title = "还没同步课表",
            subtitle = "去课表页点右上角的「同步」，从学习通抓取本学期课表。",
            accent = MaterialTheme.colorScheme.primary,
            footer = null,
            onClick = onGoSchedule
        )
        return
    }

    if (current != null) {
        HeroLayout(
            tag = "$dateText · 正在上",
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
            accent = courseColorOf(colorMap, current.session.courseId),
            footer = "还剩 ${countdownText(now, current.end)}",
            onClick = { onOpenCourse(current.session.courseId) }
        )
        return
    }

    if (next != null) {
        HeroLayout(
            tag = "$dateText · 下一节",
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
            accent = courseColorOf(colorMap, next.session.courseId),
            footer = ScheduleCalculator.formatCountdown(now, next.start),
            onClick = { onOpenCourse(next.session.courseId) }
        )
        return
    }

    HeroLayout(
        tag = dateText,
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
    // 玻璃态用半透明染色，关掉玻璃时退回实色卡，和今日页保持同一套外观。
    if (LocalAppearance.current.glassEnabled) {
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

/** 今天的课一行：只读，点了看课程详情。 */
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
        // 左侧颜色条：和课表里的色块保持同一门课同一颜色。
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
                    Badge(text = "正在上")
                }
            }
            Spacer(Modifier.height(3.dp))
            Text(
                text = buildString {
                    // 校区放最前：跑错校区比走错教室更麻烦。
                    val campus = occurrence.session.campus
                    if (!campus.isNullOrBlank()) {
                        append(campus)
                        append("  ")
                    }
                    if (occurrence.location.isNotBlank()) {
                        append(occurrence.location)
                        append("  ")
                    }
                    append("第 ${occurrence.session.startSection} 节")
                    if (occurrence.session.endSection != occurrence.session.startSection) {
                        append("-${occurrence.session.endSection} 节")
                    }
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

/** 一条未完成的待办。整行可点进编辑，左侧圆圈直接勾完成。 */
@Composable
private fun TodoRow(
    task: TodoTask,
    now: LocalDateTime,
    today: java.time.LocalDate,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
    onDelete: () -> Unit
) {
    val overdue = task.isOverdue(now)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(glassSurfaceColor())
            .clickable(onClick = onOpen)
            .padding(vertical = 10.dp, horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .border(1.5.dp, MaterialTheme.colorScheme.primary, CircleShape)
                .clickable(onClick = onToggle)
        )
        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = task.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium
            )
            val detail = todoDetailText(task, today, overdue)
            if (detail.isNotEmpty()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (overdue) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
        }

        Spacer(Modifier.width(8.dp))
        TextButton(
            onClick = onDelete,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
        ) {
            Text(text = "删除", style = MaterialTheme.typography.labelMedium)
        }
    }
}

/** 一条已完成的待办：变灰划掉，点圆圈恢复成未完成。 */
@Composable
private fun DoneTodoRow(
    task: TodoTask,
    today: java.time.LocalDate,
    onToggle: () -> Unit,
    onDelete: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(glassSurfaceColor())
            .padding(vertical = 8.dp, horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary)
                .clickable(onClick = onToggle),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "✓",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onPrimary
            )
        }
        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = task.title,
                style = MaterialTheme.typography.bodyLarge,
                textDecoration = TextDecoration.LineThrough,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            val detail = todoDetailText(task, today, false)
            if (detail.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                )
            }
        }

        Spacer(Modifier.width(8.dp))
        TextButton(
            onClick = onDelete,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
        ) {
            Text(text = "删除", style = MaterialTheme.typography.labelMedium)
        }
    }
}

/**
 * 待办第二行的小字。
 *
 * 顺序是「什么时候 → 逾期没有 → 会不会提醒 → 会不会进课表」：
 * 前两项决定要不要现在动手，后两项是设置的回显，越往后越次要。
 */
private fun todoDetailText(task: TodoTask, today: java.time.LocalDate, overdue: Boolean): String {
    val parts = mutableListOf<String>()
    task.dueAt?.let { parts += dueText(it, today) }
    if (overdue) {
        parts += "已逾期"
    } else if (task.dueAt != null) {
        parts += leadText(task.remindMinutesBefore)
    }
    if (task.showInTimetable && task.dueAt != null) {
        parts += "显示在课表"
    }
    if (!task.courseName.isBlank()) {
        parts += task.courseName
    }
    return parts.joinToString(" · ")
}

/** 小号胶囊徽章。项目没有图标库，纯文字。 */
@Composable
private fun Badge(text: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(MaterialTheme.colorScheme.primary)
            .padding(horizontal = 5.dp, vertical = 1.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimary
        )
    }
}

/** 「还有 12 分钟」这种短计数文案。 */
private fun countdownText(from: LocalDateTime, to: LocalDateTime): String {
    val minutes = java.time.temporal.ChronoUnit.MINUTES.between(from, to)
    return when {
        minutes <= 0 -> "不到 1 分钟"
        minutes < 60 -> "$minutes 分钟"
        else -> "${minutes / 60} 小时 ${minutes % 60} 分"
    }
}
