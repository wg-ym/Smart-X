package com.example.smartlife.ui.schedule

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.example.smartlife.model.AppData
import com.example.smartlife.model.Occurrence
import com.example.smartlife.model.SectionTime
import com.example.smartlife.model.SectionTimes
import com.example.smartlife.model.TodoTask
import com.example.smartlife.schedule.ScheduleCalculator
import com.example.smartlife.ui.components.CourseOnColor
import com.example.smartlife.ui.components.InfoCard
import com.example.smartlife.ui.components.courseColorMap
import com.example.smartlife.ui.components.courseColorOf
import com.example.smartlife.ui.components.rememberNow
import com.example.smartlife.ui.components.toHhmm
import java.time.LocalDate

/** 每一节课在网格里的固定高度。 */
private val SECTION_HEIGHT = 52.dp

/** 左侧节次栏宽度。 */
private val SECTION_COLUMN_WIDTH = 30.dp

/** 每个星期列的固定宽度；7 列加起来超过屏幕时可以横向滚动。 */
private val DAY_COLUMN_WIDTH = 46.dp

private val WEEKDAY_LABELS = listOf("一", "二", "三", "四", "五", "六", "日")

/**
 * 课表周视图。
 *
 * 网格用普通 Column + Row 实现（最多 16 行，不需要 Lazy）：
 * 7 列在手机上偏窄，所以整体支持横向滚动；
 * 每门课渲染成色块，高度 = 跨过的节数 × 单节高度。
 */
@Composable
fun ScheduleScreen(
    data: AppData,
    isLoggedIn: Boolean,
    syncing: Boolean,
    onSync: () -> Unit,
    onLogin: () -> Unit,
    onOpenCourse: (String) -> Unit
) {
    // 用每分钟刷新一次的时钟取「今天」：App 长期停在课表页跨过午夜时，
    // 今天列的高亮和周次也会跟着更新，而不是停在打开那一刻。
    val now = rememberNow()
    val today = now.toLocalDate()
    val currentWeek = ScheduleCalculator.weekOfTerm(data, today)
    val safeCurrentWeek = if (currentWeek <= 0) 1 else currentWeek

    // 记录「相对本周偏移」而不是绝对周次：跨周后重进页面，仍然停留在当前周附近，
    // 而不会像绝对周次那样卡在上一周。
    var weekOffset by rememberSaveable { mutableIntStateOf(0) }
    // 同时夹到 1..总周数，避免滑出学期范围（未设置开学日期时 totalWeeks 依然有效）。
    val maxWeek = data.totalWeeks.coerceAtLeast(1)
    val shownWeek = (safeCurrentWeek + weekOffset).coerceIn(1, maxWeek)
    // 点击时以「当前显示的周次」为基准算目标周次，再折算回偏移量。
    // 这样即使开学日期设置得让本周超出总周数，前后翻页也不会卡住。
    val stepWeek: (Int) -> Unit = { step ->
        val target = (shownWeek + step).coerceIn(1, maxWeek)
        weekOffset = target - safeCurrentWeek
    }

    val monday = remember(data.termStart, today, shownWeek) {
        val termBase = data.termStart ?: today
        val mondayOfBase = termBase.minusDays((termBase.dayOfWeek.value - 1).toLong())
        mondayOfBase.plusWeeks((shownWeek - 1).toLong())
    }

    Column(modifier = Modifier.fillMaxSize()) {
        WeekHeader(
            data = data,
            shownWeek = shownWeek,
            currentWeek = safeCurrentWeek,
            syncing = syncing,
            canGoBack = shownWeek > 1,
            canGoForward = shownWeek < maxWeek,
            onPrevWeek = { stepWeek(-1) },
            onNextWeek = { stepWeek(1) },
            onBackToCurrent = { weekOffset = 0 },
            onSync = onSync
        )

        when {
            !isLoggedIn -> Box(modifier = Modifier.padding(16.dp)) {
                InfoCard(
                    title = "还没登录学习通",
                    message = "登录后才能自动获取你的课表和课程。账号密码只在你自己手机上输入，App 不保存明文密码。",
                    actionText = "登录学习通",
                    onAction = onLogin
                )
            }

            !data.hasTimetable -> Box(modifier = Modifier.padding(16.dp)) {
                InfoCard(
                    title = "还没有课表",
                    message = "点右上角的「同步」，从学习通抓取本学期课表。如果抓不到课程，可以稍后再试一次。",
                    actionText = if (syncing) "正在同步…" else "立即同步",
                    actionEnabled = !syncing,
                    onAction = onSync
                )
            }

            else -> TimetableGrid(
                data = data,
                monday = monday,
                today = today,
                onOpenCourse = onOpenCourse
            )
        }
    }
}

/** 顶部：周次、上一周/下一周/回到本周、同步。 */
@Composable
private fun WeekHeader(
    data: AppData,
    shownWeek: Int,
    currentWeek: Int,
    syncing: Boolean,
    canGoBack: Boolean,
    canGoForward: Boolean,
    onPrevWeek: () -> Unit,
    onNextWeek: () -> Unit,
    onBackToCurrent: () -> Unit,
    onSync: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "第 $shownWeek 周",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = when {
                    data.termStart == null -> "还没设置开学日期，周次仅供参考"
                    shownWeek == currentWeek -> "本周"
                    else -> "今天在第 $currentWeek 周"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        TextButton(onClick = onPrevWeek, enabled = canGoBack) { Text("<") }
        TextButton(onClick = onNextWeek, enabled = canGoForward) { Text(">") }
        TextButton(onClick = onBackToCurrent, enabled = shownWeek != currentWeek) { Text("本周") }

        if (syncing) {
            Box(modifier = Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        } else {
            TextButton(onClick = onSync) { Text("同步") }
        }
    }
}

/**
 * 课表网格主体。
 *
 * 横向滚动套在整块内容外面（表头 + 网格一起滚），保证星期列和表头永远对齐；
 * 纵向滚动只作用在网格区域，表头保持可见。
 */
@Composable
private fun TimetableGrid(
    data: AppData,
    monday: LocalDate,
    today: LocalDate,
    onOpenCourse: (String) -> Unit
) {
    // 左侧时间列显示「主用作息」；网格行数取所有作息里最多的那套，
    // 否则 12 节课的校区和 10 节课的校区混在一起时，节次大的课会被截断。
    val primarySections = remember(data.sections, data.sectionGroups) {
        val groupId = ScheduleCalculator.primaryGroupId(data)
        val group = data.allSectionGroups().firstOrNull { it.id == groupId }
        SectionTimes.normalize(group?.sections ?: data.sections)
    }
    val sectionCount = remember(data) { ScheduleCalculator.gridSectionCount(data) }
    val byDay = remember(data, monday) { ScheduleCalculator.weekOccurrences(data, monday) }
    val colorMap = remember(data) { courseColorMap(data.courses.map { it.id }) }
    // 用户勾了「显示在课表」的待办。只按时间落在哪一节来定位，
    // 不参与课程列的对齐计算，所以单独取一份。
    val todos = remember(data) { data.timetableTodos() }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        // 屏幕够宽时均分剩余空间；不够宽就退回固定列宽并允许横向滚动。
        val available = maxWidth - SECTION_COLUMN_WIDTH
        val fitsOnScreen = available >= DAY_COLUMN_WIDTH * 7
        val columnWidth = if (fitsOnScreen) available / 7 else DAY_COLUMN_WIDTH
        val hScroll = rememberScrollState()
        val vScroll = rememberScrollState()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(if (fitsOnScreen) Modifier else Modifier.horizontalScroll(hScroll))
        ) {
            // 星期表头：日期数字，今天高亮。
            Row {
                Spacer(Modifier.width(SECTION_COLUMN_WIDTH))
                for (day in 1..7) {
                    val date = monday.plusDays((day - 1).toLong())
                    val isToday = date == today
                    val tint = if (isToday) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                    Column(
                        modifier = Modifier
                            .width(columnWidth)
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = WEEKDAY_LABELS[day - 1],
                            style = MaterialTheme.typography.labelMedium,
                            color = tint,
                            fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal
                        )
                        Text(
                            text = date.dayOfMonth.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = tint
                        )
                    }
                }
            }

            Column(modifier = Modifier.verticalScroll(vScroll)) {
                Row {
                    SectionTimeColumn(sections = primarySections, rowCount = sectionCount)
                    for (day in 1..7) {
                        val date = monday.plusDays((day - 1).toLong())
                        DayColumn(
                            data = data,
                            occurrences = byDay[day].orEmpty(),
                            // 待办按到期日归到对应的列，跨周翻页时自然跟着走。
                            todos = todos.filter { it.dueAt?.toLocalDate() == date },
                            sectionCount = sectionCount,
                            isToday = date == today,
                            columnWidth = columnWidth,
                            colorMap = colorMap,
                            onOpenCourse = onOpenCourse
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

/**
 * 最左侧的「第几节 + 开始时间」。
 *
 * 行数跟网格一致，但时间只印主用作息里有的那些节次；
 * 超出的行留空——避免用一套作息的时间去标注另一套作息的课。
 */
@Composable
private fun SectionTimeColumn(sections: List<SectionTime>, rowCount: Int) {
    Column(modifier = Modifier.width(SECTION_COLUMN_WIDTH)) {
        repeat(rowCount) { index ->
            val section = sections.getOrNull(index)
            Box(
                modifier = Modifier
                    .height(SECTION_HEIGHT)
                    .fillMaxWidth(),
                contentAlignment = Alignment.TopCenter
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "${index + 1}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (section != null) {
                        Text(
                            text = section.start,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

/**
 * 一天的列：先铺每节的格线做背景，再把课程色块按节次偏移叠上去。
 */
@Composable
private fun DayColumn(
    data: AppData,
    occurrences: List<Occurrence>,
    todos: List<TodoTask>,
    sectionCount: Int,
    isToday: Boolean,
    columnWidth: Dp,
    colorMap: Map<String, Color>,
    onOpenCourse: (String) -> Unit
) {
    // 兜底：节次数量为 0 时 coerceIn(0, -1) 会抛 IllegalArgumentException。
    val safeSectionCount = sectionCount.coerceAtLeast(1)
    val totalHeight = SECTION_HEIGHT * safeSectionCount
    Box(
        modifier = Modifier
            .width(columnWidth)
            .height(totalHeight)
            .padding(horizontal = 1.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(
                if (isToday) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
            )
    ) {
        // 每节一条分隔线，让空白区域也有节奏。
        Column(modifier = Modifier.fillMaxSize()) {
            repeat(safeSectionCount) {
                Box(
                    modifier = Modifier
                        .height(SECTION_HEIGHT)
                        .fillMaxWidth()
                        .border(
                            width = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                        )
                )
            }
        }

        // 课程色块：用 offset 定位到绝对节次位置。
        // 这里必须用 offset 而不是 Column + Spacer——Spacer 会累积上一个色块占掉的高度，
        // 导致同一天第二门课被越推越靠下。
        for (occurrence in occurrences) {
            val startIndex = (occurrence.session.startSection - 1).coerceIn(0, safeSectionCount - 1)
            val endIndex = (occurrence.session.endSection - 1).coerceIn(startIndex, safeSectionCount - 1)
            val blockHeight: Dp = SECTION_HEIGHT * (endIndex - startIndex + 1)
            CourseBlock(
                occurrence = occurrence,
                height = blockHeight,
                color = courseColorOf(colorMap, occurrence.session.courseId),
                onClick = { onOpenCourse(occurrence.session.courseId) },
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset(y = SECTION_HEIGHT * startIndex)
            )
        }

        // 待办画在课程之后，并显式抬高层级：两者时间撞上时，
        // 用户真正需要「现在去做」的那条不能被课程色块盖住。
        for (task in todos) {
            val due = task.dueAt ?: continue
            val sectionIndex = sectionIndexForTime(data.sections, due.toLocalTime(), safeSectionCount)
            TodoBlock(
                task = task,
                height = SECTION_HEIGHT,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset(y = SECTION_HEIGHT * sectionIndex)
                    .zIndex(1f)
            )
        }
    }
}
/**
 * 某个时刻落在第几节（0 起）。
 *
 * 用默认作息 [AppData.sections] 换算：待办不属于任何一门课，
 * 没有自己的 [CourseSession]，所以不能走 data.sectionsFor。
 * 早于第一节的钉在第一节，晚于最后一节的钉在最后一节——宁可位置略有偏差，
 * 也不能让它掉到网格外面看不见。
 */
private fun sectionIndexForTime(
    sections: List<SectionTime>,
    time: java.time.LocalTime,
    safeSectionCount: Int
): Int {
    val normalized = SectionTimes.normalize(sections)
    val lastIndex = minOf(normalized.lastIndex, safeSectionCount - 1)
    if (lastIndex < 0) return 0
    val seconds = time.toSecondOfDay()
    // 第一个「还没下课」的节次就是它所在的节；都没有就是已经超过最后一节。
    val hit = normalized.indexOfFirst { it.endTime.toSecondOfDay() > seconds }
    val index = if (hit < 0) normalized.lastIndex else hit
    return index.coerceIn(0, lastIndex)
}

/**
 * 课表里的待办块。
 *
 * 和课程色块刻意做得不一样：半透明填充 + 细边框 + 文字「待办」标签，
 * 一眼能分出「这是我的提醒」还是「这是课」。高度固定一节课，
 * 不跨节——跨节的话和课程重叠时会糊成一片。
 */
@Composable
private fun TodoBlock(
    task: TodoTask,
    height: Dp,
    modifier: Modifier = Modifier
) {
    val accent = MaterialTheme.colorScheme.primary
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .padding(1.5.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(accent.copy(alpha = 0.22f))
            .border(1.dp, accent.copy(alpha = 0.85f), RoundedCornerShape(5.dp))
            .padding(horizontal = 3.dp, vertical = 2.dp)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            val due = task.dueAt
            Text(
                text = if (due != null) "待办 ${due.toHhmm()}" else "待办",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = task.title,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * 单个课程色块：课程名 + 地点 + 自己作息的真实时间。
 *
 * 时间来自这门课所属的作息表（多校区时各校区不同），不由左侧时间列推导，
 * 所以块上印的时间永远和详情页、提醒一致。
 */
@Composable
private fun CourseBlock(
    occurrence: Occurrence,
    height: Dp,
    color: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    // 单节高的块只有 52dp：7 列时每列 46dp，课程名占两行就已经塞满，
    // 再放地点和时间会挤到块外面去。所以按高度分级显示，绝不硬塞。
    val twoSections = height >= SECTION_HEIGHT * 2
    val threeSections = height >= SECTION_HEIGHT * 3

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .padding(1.5.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(color)
            .clickable(onClick = onClick)
            .padding(horizontal = 3.dp, vertical = 2.dp)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Text(
                text = occurrence.courseName,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                color = CourseOnColor,
                fontWeight = FontWeight.Medium,
                // 两节高的块最多两行课名，再多就把下面的地点和时间顶出块外。
                maxLines = if (threeSections) 3 else if (twoSections) 2 else 1,
                overflow = TextOverflow.Ellipsis
            )
            if (twoSections) {
                // 底部那行留给时间；地点和校区挤在一行会互相截断，
                // 所以校区只在块够高时单独占一行，短块里干脆不显示。
                val campus = occurrence.session.campus
                if (threeSections && !campus.isNullOrBlank()) {
                    Text(
                        text = campus,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                        color = CourseOnColor.copy(alpha = 0.9f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (occurrence.location.isNotBlank()) {
                    Text(
                        text = occurrence.location,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                        color = CourseOnColor.copy(alpha = 0.85f),
                        // 7 列 46dp 下「教学楼B403」这种地点要两行才放得下，
                        // 只给一行会被截成「教学楼B…」，等于没写教室。
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                // 用 weight 把时间顶到块底部：块变高时多出来的空白留在中间，
                // 而不是让时间和地点紧贴着往下漂。
                Spacer(Modifier.weight(1f))
                // 块的高度会变，宽度不会：7 列铺满屏宽时每列只有 46dp。
                // 所以「08:45-12:05」这种区间无论块多高都放不进一行，
                // 高块改成开始、结束各占一行，低块只印开始时间。
                if (threeSections) {
                    Text(
                        text = occurrence.start.toHhmm(),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                        color = CourseOnColor.copy(alpha = 0.8f),
                        maxLines = 1
                    )
                    Text(
                        text = occurrence.end.toHhmm(),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                        color = CourseOnColor.copy(alpha = 0.8f),
                        maxLines = 1
                    )
                } else {
                    Text(
                        text = occurrence.start.toHhmm(),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                        color = CourseOnColor.copy(alpha = 0.8f),
                        maxLines = 1
                    )
                }
            }
        }
    }
}
