package com.example.smartlife.ui.progress

import androidx.compose.animation.animateContentSize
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.smartlife.model.CourseProgress
import com.example.smartlife.model.ExamItem
import com.example.smartlife.model.WorkItem
import com.example.smartlife.ui.components.InfoCard
import com.example.smartlife.ui.components.SectionCard
import com.example.smartlife.ui.components.TitleBar
import com.example.smartlife.ui.components.formatSyncTime
import com.example.smartlife.ui.components.toHhmm
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/**
 * 学习进度页：课程任务点进度 + 作业清单 + 考试剩余时间。
 *
 * 三种信息来源同一次抓取（见 data.progress），拆成三页只会让人反复切换，
 * 所以合成一页：先给「有几门课、几条没交、几场要考」的概览，
 * 再按截止时间排的提醒，最后是每门课的明细（默认折叠，避免一屏塞满）。
 *
 * [now] 由调用方传（AppRoot 用 rememberNow 每分钟刷一次）：
 * 本页只读时间，自己起时钟会和页面别处的倒计时对不上。
 */
@Composable
fun ProgressScreen(
    data: com.example.smartlife.model.AppData,
    isLoggedIn: Boolean,
    now: java.time.LocalDateTime,
    syncing: Boolean,
    onSync: () -> Unit,
    onLogin: () -> Unit,
    onOpenTask: (url: String) -> Unit,
    onGoTodo: () -> Unit,
    actions: ProgressActions,
    modifier: Modifier = Modifier
) {
    // 未登录 / 没抓过数据时不渲染课程列表，只给一张引导卡。
    if (!isLoggedIn || data.progress.isEmpty()) {
        Column(modifier = modifier.fillMaxSize()) {
            TitleBar(title = "课程进度")
            Column(modifier = Modifier.padding(16.dp)) {
                if (!isLoggedIn) {
                    InfoCard(
                        title = "还没登录学习通",
                        message = "登录后才能抓课程进度和作业。账号密码只在你自己手机上输入，App 不保存明文密码。",
                        actionText = "登录学习通",
                        onAction = onLogin
                    )
                } else {
                    InfoCard(
                        title = "还没抓过课程进度",
                        message = "点下面的按钮去学习通抓一次，会顺便把作业和考试的截止时间一起拿回来。",
                        actionText = if (syncing) "正在抓取…" else "立即抓取",
                        actionEnabled = !syncing,
                        onAction = onSync
                    )
                }
            }
        }
        return
    }

    // 展开状态只放课程 id，且刻意用 remember 而不是 rememberSaveable：
    // rememberSaveable 会把值写进 Bundle，Set/List<String> 本身不是可保存类型，
    // 用 listSaver 包一层又会给每个 id 配一次保存/恢复逻辑，收益只是「转屏后不丢展开态」。
    // 展开态是纯视觉的瞬时状态，转屏后回到全部折叠完全可以接受，所以不做保存。
    var expandedIds by remember { mutableStateOf(setOf<String>()) }

    val undoneCount = data.undoneWorks().size
    val openExamCount = data.openExams().size
    val deadlines = data.upcomingDeadlines(now).take(5)

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            TitleBar(title = "课程进度")
        }

        // 概览：三个数字，回答「我还有多少事」。
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatCard(
                    value = "${data.progress.size} 门",
                    label = "课程",
                    modifier = Modifier.weight(1f)
                )
                StatCard(
                    value = "$undoneCount 条",
                    label = "未交作业",
                    modifier = Modifier.weight(1f)
                )
                StatCard(
                    value = "$openExamCount 场",
                    label = "待办考试",
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // 最近截止：只取最近的 5 条，再多就应该去按课程逐门看了。
        item {
            SectionCard(title = "最近 30 天截止") {
                if (deadlines.isEmpty()) {
                    Text(
                        text = "最近 30 天没有要截止的",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    for (entry in deadlines) {
                        DeadlineRow(now = now, dueAt = entry.first, label = entry.second)
                    }
                }
            }
        }

        itemsIndexed(
            items = data.progress,
            key = { index, course -> "course-${course.courseId}-$index" }
        ) { _, course ->
            CourseCard(
                course = course,
                now = now,
                expanded = expandedIds.contains(course.courseId),
                onToggleExpand = {
                    // setOf 是只读的，必须换一个新集合，否则 Compose 看不到变化。
                    expandedIds = if (expandedIds.contains(course.courseId)) {
                        expandedIds - course.courseId
                    } else {
                        expandedIds + course.courseId
                    }
                },
                onOpenTask = onOpenTask,
                onOpenCourse = actions.onOpenCourse
            )
        }

        item {
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "上次抓取：${formatSyncTime(data.progressSyncedAt)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onSync, enabled = !syncing) {
                        Text(if (syncing) "正在抓取…" else "立即抓取")
                    }
                }
                // 未交作业和待办页的待办是两回事，这里给一个入口让人自己去记。
                if (undoneCount > 0) {
                    TextButton(
                        onClick = onGoTodo,
                        contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp)
                    ) {
                        Text("去待办里加一条提醒", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

/** 概览里的一个数字卡。数值和单位写在一起（"3 门"），比只放数字更容易一眼读懂。 */
@Composable
private fun StatCard(value: String, label: String, modifier: Modifier = Modifier) {
    SectionCard(modifier = modifier) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** 一条「课程名 · 标题」+ 右侧倒计时。 */
@Composable
private fun DeadlineRow(now: LocalDateTime, dueAt: LocalDateTime, label: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = countdownText(now, dueAt),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.error
        )
    }
}

/**
 * 一门课的卡片。
 *
 * 默认折叠：一学期常见 10 门课上下，全展开的作业清单会滚很久，
 * 而「哪门课进度落后、哪门课还欠作业」才是打开这页的主要目的。
 */
@Composable
private fun CourseCard(
    course: CourseProgress,
    now: LocalDateTime,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onOpenTask: (url: String) -> Unit,
    onOpenCourse: (CourseProgress) -> Unit
) {
    // 卡片整体可点：折叠态的进度条、未交提示都在卡上，只让标题行可点会很别扭。
    // 圆角剪裁由 SectionCard 内部负责，这里只加点击，避免再套一层背景。
    SectionCard(modifier = Modifier.clickable(onClick = onToggleExpand)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = course.name.ifBlank { "未命名课程" },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                if (course.teacher.isNotBlank()) {
                    Text(
                        text = "教师 ${course.teacher}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (expanded) "收起" else "展开",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
        }

        Spacer(Modifier.height(10.dp))

        // 没有任务点的课（抓出来是 0/0）不画进度条：0/0 是「这门课没配任务点」，
        // 画成满格或空格都在骗人，直接一句话说清楚更省事。
        if (course.hasTaskPoints) {
            // 新签名要求 progress 传 lambda，直接写值会在 1.4 上编译不过。
            LinearProgressIndicator(
                progress = { course.percent / 100f },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "任务点 ${course.donePoints}/${course.totalPoints} · ${course.percent}%",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Text(
                text = "这门课没有任务点进度",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        val undone = course.undoneWorks
        if (undone.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "未交 ${undone.size} 条",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.error
            )
        }

        // 有些课没有「作业」页，作业以「任务」形式挂在任务页上（实测 Python程序设计）。
        // 不显示这句的话，用户只会看到作业列表空空如也，以为抓漏了。
        if (course.tasks.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "课程任务 ${course.tasks.size} 条",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary
            )
        }

        // 只取最近一场没到期的考试：一门课同时挂好几场时，
        // 卡片上列全没意义，明细展开后能看全。
        val nearestExam = course.exams
            .filter { it.open }
            .minByOrNull { it.dueAt ?: LocalDateTime.MAX }
        val nearestDue = nearestExam?.dueAt
        if (nearestExam != null && nearestDue != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (nearestDue.isAfter(now)) {
                    "考试剩余 ${remainingText(now, nearestDue)}"
                } else {
                    "考试已过截止时间"
                },
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary
            )
        }

        // 始终保留这个容器、只在里面增删内容，animateContentSize 才有旧高度可对比。
        Column(modifier = Modifier.animateContentSize()) {
            if (expanded) {
                if (course.works.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "作业（${course.works.size}）",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    for (work in course.works) {
                        WorkRow(work = work, now = now, onOpenTask = onOpenTask)
                    }
                }
                if (course.exams.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "考试（${course.exams.size}）",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    for (exam in course.exams) {
                        ExamRow(exam = exam, now = now)
                    }
                }
                if (course.tasks.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "课程任务（${course.tasks.size}）",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "这门课的作业挂在「任务」页上，学习通不给截止时间，要按自己的节奏完成。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    for (task in course.tasks) {
                        TaskRow(task = task)
                    }
                }
                if (course.works.isEmpty() && course.exams.isEmpty() && course.tasks.isEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "这门课没有作业和考试",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(8.dp))
                TextButton(
                    onClick = { onOpenCourse(course) },
                    contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp)
                ) {
                    // 文案不再写死「查看课程详情」：有排课的课进本地详情页，
                    // 纯线上课是打开学习通的课程页，两种都可能发生。
                    Text("打开课程", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

/** 一条作业：标题 + 状态徽章 + 截止时间，未交的右侧给「去交」。 */
@Composable
private fun WorkRow(work: WorkItem, now: LocalDateTime, onOpenTask: (url: String) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = work.title.ifBlank { "未命名作业" },
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f, fill = false),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (work.status.isNotBlank()) {
                    Spacer(Modifier.width(6.dp))
                    StatusBadge(work = work)
                }
            }
            val due = work.dueAt
            if (due != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    // 已过截止就只写「已截止」：再印一个过去的日期没有信息量。
                    text = if (due.isAfter(now)) "截止 ${shortDateTime(due)}" else "已截止",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (due.isAfter(now)) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.error
                    }
                )
            }
        }
        // 没有详情页地址就没法跳转，按钮点了也是空动作，干脆不显示。
        if (work.undone && work.taskUrl.isNotBlank()) {
            Spacer(Modifier.width(8.dp))
            TextButton(
                onClick = { onOpenTask(work.taskUrl) },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text("去交", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/** 一条课程任务：只有标题和「进行中」，学习通这个页面不给截止时间。 */
@Composable
private fun TaskRow(task: WorkItem) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = task.title.ifBlank { "未命名任务" },
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f, fill = false),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.width(6.dp))
        BoxedBadge(
            text = task.status.ifBlank { "进行中" },
            background = MaterialTheme.colorScheme.primaryContainer,
            foreground = MaterialTheme.colorScheme.onPrimaryContainer
        )
    }
}

/** 一场考试：标题 + 状态 + 剩余时间（或学习通原文）。 */
@Composable
private fun ExamRow(exam: ExamItem, now: LocalDateTime) {
    Column(modifier = Modifier.padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = exam.title.ifBlank { "未命名考试" },
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f, fill = false),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (exam.status.isNotBlank()) {
                Spacer(Modifier.width(6.dp))
                BoxedBadge(
                    text = exam.status,
                    background = if (exam.done) {
                        MaterialTheme.colorScheme.surfaceVariant
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    foreground = if (exam.done) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onPrimary
                    }
                )
            }
        }
        val due = exam.dueAt
        val remain = when {
            due != null && due.isAfter(now) -> "剩余 ${remainingText(now, due)}"
            // 抓取时带回来的相对文案，拿不到绝对时间点时它是唯一的剩余信息。
            exam.remainText.isNotBlank() -> exam.remainText
            due != null -> "已过截止时间"
            else -> ""
        }
        if (remain.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = remain,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (exam.tip.isNotBlank()) {
            Text(
                text = exam.tip,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** 作业状态徽章：未交用 error 色，已完成用灰底，其余（待批阅）用主色。 */
@Composable
private fun StatusBadge(work: WorkItem) {
    val background = when {
        work.undone -> MaterialTheme.colorScheme.error
        work.done -> MaterialTheme.colorScheme.surfaceVariant
        else -> MaterialTheme.colorScheme.primary
    }
    val foreground = when {
        work.undone -> MaterialTheme.colorScheme.onError
        work.done -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.onPrimary
    }
    BoxedBadge(text = work.status, background = background, foreground = foreground)
}

/** 小号纯文字徽章。项目没有图标库，状态一律用文字 + 底色区分。 */
@Composable
private fun BoxedBadge(text: String, background: Color, foreground: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(background)
            .padding(horizontal = 5.dp, vertical = 1.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = foreground
        )
    }
}

/**
 * 距离截止的倒计时文案。
 *
 * 不用 String.format：它跟随系统 Locale，阿拉伯语等区域会输出非 ASCII 数字，
 * 界面上就会冒出认不出来的「٣ 天后」。这里手拼字符串。
 */
private fun countdownText(now: LocalDateTime, target: LocalDateTime): String {
    val minutes = ChronoUnit.MINUTES.between(now, target)
    return when {
        minutes <= 0L -> "已截止"
        minutes < 60L -> "还剩 $minutes 分钟"
        minutes < 60L * 24L -> "${minutes / 60L} 小时后"
        else -> "${minutes / (60L * 24L)} 天后"
    }
}

/** 不带「还剩」前缀的剩余量，拼在「考试剩余 …」里面用。「已截止」自己成句，不套前缀。 */
private fun remainingText(now: LocalDateTime, target: LocalDateTime): String {
    val minutes = ChronoUnit.MINUTES.between(now, target)
    return when {
        minutes <= 0L -> "已截止"
        minutes < 60L -> "$minutes 分钟"
        minutes < 60L * 24L -> "${minutes / 60L} 小时 ${minutes % 60L} 分"
        else -> "${minutes / (60L * 24L)} 天"
    }
}

/** 「11-04 23:00」。手写补零，理由同 [countdownText]。 */
private fun shortDateTime(at: LocalDateTime): String {
    val month = if (at.monthValue < 10) "0${at.monthValue}" else "${at.monthValue}"
    val day = if (at.dayOfMonth < 10) "0${at.dayOfMonth}" else "${at.dayOfMonth}"
    return "$month-$day ${at.toHhmm()}"
}
