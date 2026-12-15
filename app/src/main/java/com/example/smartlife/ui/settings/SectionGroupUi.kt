package com.example.smartlife.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.smartlife.model.AppData
import com.example.smartlife.model.CourseSession
import com.example.smartlife.model.SectionGroup
import com.example.smartlife.model.SectionTime
import com.example.smartlife.model.SectionTimes
import com.example.smartlife.ui.components.dayName
import java.time.LocalTime

// ---------------- 数据整理 ----------------

/** 取某套作息表的节次（已归一化：空表回退默认、超 16 节截断）。 */
internal fun sectionsOf(group: SectionGroup): List<SectionTime> =
    SectionTimes.normalize(group.sections)

/**
 * 这套作息表当前有多少条排课在用。
 *
 * 注意 `sectionGroupId == null` 和 `== "default"` 都指向默认那套：
 * [SectionTimes.resolve] 在 sectionGroups 里找不到 id 时会回退到全局 sections，
 * 而默认那组不在 sectionGroups 里，所以两者等价。
 */
internal fun sessionsInGroup(data: AppData, groupId: String): List<CourseSession> =
    data.sessions.filter { session ->
        if (groupId == SectionTimes.DEFAULT_GROUP_ID) {
            session.sectionGroupId == null || session.sectionGroupId == SectionTimes.DEFAULT_GROUP_ID
        } else {
            session.sectionGroupId == groupId
        }
    }

/**
 * 把节数减到 [newCount] 时会「超出」的排课条数。
 *
 * 只统计用这套作息的课：别的校区的课有自己的作息表，跟这套减节无关。
 */
internal fun sessionsBeyondCount(data: AppData, groupId: String, newCount: Int): Int =
    sessionsInGroup(data, groupId).count { it.endSection > newCount }

/**
 * 「按课程指定作息」里的一行。
 *
 * 大多数课程一行代表整门课（[sessionKey] 为 null，按 courseId 改）；
 * 当同一门课在不同校区各有排课时，拆成按单条时段设置的行（[sessionKey] 非空）。
 */
internal data class GroupTarget(
    val courseId: String,
    val courseName: String,
    val subtitle: String,
    val groupId: String?,
    val sessionKey: String?,
    val startSection: Int?
) {
    /** 稳定且可存进 Bundle 的行标识，用于记住「正在给哪一行选作息」。 */
    val rowKey: String get() = "$courseId|${sessionKey.orEmpty()}"
}

/**
 * 生成「按课程指定作息」的列表，按课程名排序。
 *
 * 同一 courseId 的多条时段如果指向不同的作息表，就逐条列出，
 * 否则只列一行代表整门课——避免把简单情况做得比实际复杂。
 */
internal fun buildGroupTargets(data: AppData): List<GroupTarget> {
    val sessionsByCourse = data.sessions.groupBy { it.courseId }

    // 以 data.courses 为准，但把只在 sessions 里出现的课程也补上，
    // 避免课程表与排课不一致时用户看不到那门课。
    val names = LinkedHashMap<String, String>()
    data.courses.forEach { names[it.id] = it.name }
    data.sessions.forEach { session ->
        if (session.courseId !in names) names[session.courseId] = session.courseName
    }

    val out = mutableListOf<GroupTarget>()
    names.entries.sortedBy { it.value }.forEach { (courseId, courseName) ->
        val sessions = sessionsByCourse[courseId].orEmpty()
        val distinctGroups = sessions.map { it.sectionGroupId }.distinct()
        when {
            sessions.isEmpty() -> out += GroupTarget(
                courseId = courseId,
                courseName = courseName,
                subtitle = "还没有排课",
                groupId = null,
                sessionKey = null,
                startSection = null
            )

            distinctGroups.size <= 1 -> {
                val first = sessions.first()
                out += GroupTarget(
                    courseId = courseId,
                    courseName = courseName,
                    // 多校区学校里「哪门课在哪个校区」是用户选作息的主要依据，
                    // 排在段数前面比排在后面更有用。
                    subtitle = first.campus?.takeIf { it.isNotBlank() }
                        ?.let { "$it · ${sessions.size} 段排课" }
                        ?: "${sessions.size} 段排课",
                    groupId = first.sectionGroupId,
                    sessionKey = null,
                    startSection = null
                )
            }

            else -> sessions
                .sortedWith(compareBy({ it.dayOfWeek }, { it.startSection }))
                .forEach { session ->
                    val where = session.campus?.takeIf { it.isNotBlank() }
                    out += GroupTarget(
                        courseId = courseId,
                        courseName = courseName,
                        subtitle = buildString {
                            if (where != null) append(where).append(" · ")
                            append(dayName(session.dayOfWeek))
                            append(" 第 ")
                            append(session.startSection)
                            append("-")
                            append(session.endSection)
                            append(" 节")
                        },
                        groupId = session.sectionGroupId,
                        sessionKey = session.key,
                        startSection = session.startSection
                    )
                }
        }
    }
    return out
}

/**
 * 某行当前用的作息怎么显示。
 *
 * 跟随默认时补上这一节的实际上课时间，用户一眼就能确认「默认作息到底是几点」。
 */
internal fun groupDisplayName(data: AppData, groups: List<SectionGroup>, target: GroupTarget): String {
    val groupId = target.groupId
    if (groupId == null || groupId == SectionTimes.DEFAULT_GROUP_ID) {
        val list = SectionTimes.normalize(data.sections)
        if (target.startSection == null) return "默认作息"
        val index = (target.startSection - 1).coerceIn(0, list.lastIndex)
        return "默认作息（第 ${target.startSection} 节 ${list[index].start}）"
    }
    val group = groups.firstOrNull { it.id == groupId } ?: return "作息表已失效"
    if (target.startSection == null) return group.name
    val list = sectionsOf(group)
    val index = (target.startSection - 1).coerceIn(0, list.lastIndex)
    return "${group.name}（第 ${target.startSection} 节 ${list[index].start}）"
}

// ---------------- 组件 ----------------

/**
 * 作息表切换器。只有一套作息时不显示——单选项没有意义，只会占掉一屏空间。
 */
@Composable
internal fun SectionGroupSelector(
    groups: List<SectionGroup>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (groups.size <= 1) return
    Row(modifier = modifier.horizontalScroll(rememberScrollState())) {
        groups.forEachIndexed { index, group ->
            FilterChip(
                selected = group.id == selectedId,
                onClick = { onSelect(group.id) },
                label = { Text(group.name) },
                modifier = Modifier.padding(end = if (index == groups.lastIndex) 0.dp else 8.dp)
            )
        }
    }
}

/** 「节数」增减一行：共 N 节 + 减/加。 */
@Composable
internal fun SectionCountRow(
    count: Int,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "节数",
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f)
        )
        TextButton(
            onClick = onDecrease,
            enabled = count > SectionTimes.MIN_SECTIONS
        ) { Text("－") }
        Text(
            text = "共 $count 节",
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium
        )
        TextButton(
            onClick = onIncrease,
            enabled = count < SectionTimes.MAX_SECTIONS
        ) { Text("＋") }
    }
}

/**
 * 单节课时间的编辑对话框。
 *
 * M3 1.4 的 TimePicker 一个对话框里只能放一个（钟面较大），
 * 所以这里用 12/24 小时制的文本输入更省事：直接填 HH:mm，两个 OutlinedTextField。
 */
@Composable
internal fun SectionTimeEditor(
    sectionNumber: Int,
    initial: SectionTime,
    onDismiss: () -> Unit,
    onConfirm: (String, String) -> Unit
) {
    // 用 rememberSaveable：弹窗开着时旋转屏幕不会把用户输入的内容丢掉，
    // 也不会出现「节次下标恢复了、输入框却清空」的半恢复状态。
    // 以节次和初始值为 key，换一节编辑时一定是干净的输入框。
    var startText by rememberSaveable(sectionNumber, initial) { mutableStateOf(initial.start) }
    var endText by rememberSaveable(sectionNumber, initial) { mutableStateOf(initial.end) }
    var error by rememberSaveable(sectionNumber, initial) { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("第 $sectionNumber 节时间") },
        text = {
            Column {
                Text(
                    text = "格式 HH:mm，例如 08:00。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                Row {
                    OutlinedTextField(
                        value = startText,
                        onValueChange = {
                            startText = it
                            error = null
                        },
                        label = { Text("开始") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp)
                    )
                    OutlinedTextField(
                        value = endText,
                        onValueChange = {
                            endText = it
                            error = null
                        },
                        label = { Text("结束") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                if (error != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = error.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val start = parseTime(startText)
                    val end = parseTime(endText)
                    when {
                        start == null -> error = "开始时间格式不对，请用 HH:mm。"
                        end == null -> error = "结束时间格式不对，请用 HH:mm。"
                        !end.isAfter(start) -> error = "结束时间必须晚于开始时间。"
                        else -> onConfirm(formatTime(start), formatTime(end))
                    }
                }
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

/**
 * 减少节数前的确认。
 *
 * 直接截断会让「第 11、12 节有课」的排课在新节数下算出越界时间，
 * 必须让用户明确知道自己正在把哪些课挤出去，而不是静默改坏。
 */
@Composable
internal fun DecreaseSectionsDialog(
    newCount: Int,
    affectedCount: Int,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("减少节数") },
        text = {
            Text(
                "第 $newCount 节之后还有 $affectedCount 门课，" +
                    "减少节数后这些课的时间会显示异常，确定继续？"
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text("确定") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

/**
 * 给某门课（或某一条排课）选作息表。
 *
 * 「跟随默认」和「默认作息」是同一套作息，所以只列前者，
 * 避免界面上出现两个选项指向同一结果。
 */
@Composable
internal fun SessionGroupPickerDialog(
    title: String,
    currentGroupId: String?,
    groups: List<SectionGroup>,
    onDismiss: () -> Unit,
    onPick: (String?) -> Unit
) {
    val followsDefault = currentGroupId == null || currentGroupId == SectionTimes.DEFAULT_GROUP_ID
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                GroupOptionRow(
                    text = "跟随默认作息",
                    selected = followsDefault,
                    onClick = { onPick(null) }
                )
                groups.forEach { group ->
                    if (group.id == SectionTimes.DEFAULT_GROUP_ID) return@forEach
                    GroupOptionRow(
                        text = group.name,
                        selected = !followsDefault && group.id == currentGroupId,
                        onClick = { onPick(group.id) }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}

@Composable
private fun GroupOptionRow(text: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Text(text = text, style = MaterialTheme.typography.bodyMedium)
    }
}

// ---------------- 解析与格式化 ----------------

/**
 * 宽松解析：接受 8:00 / 08:00 / 0800 这几种写法。
 *
 * 解析失败返回 null 而不是抛异常，由调用方展示错误文案。
 */
internal fun parseTime(raw: String): LocalTime? {
    val text = raw.trim()
    if (text.isEmpty()) return null
    val normalized = when {
        text.contains(":") -> {
            val parts = text.split(":")
            if (parts.size != 2) return null
            val hour = parts[0].trim().toIntOrNull() ?: return null
            val minute = parts[1].trim().toIntOrNull() ?: return null
            hhmmText(hour, minute) ?: return null
        }

        text.length == 4 && text.all { it.isDigit() } ->
            "${text.substring(0, 2)}:${text.substring(2)}"

        else -> return null
    }
    return runCatching { LocalTime.parse(normalized) }.getOrNull()
}

/**
 * 拼 HH:mm 文本。
 *
 * 不用 "%02d:%02d".format：String.format 跟随系统 Locale，
 * 在阿拉伯语/波斯语等环境下会输出非 ASCII 数字，
 * 写回 SectionTime 后再被 LocalTime.parse 解析就会失败。
 * 这里也顺带做范围校验，越界直接返回 null。
 */
internal fun hhmmText(hour: Int, minute: Int): String? {
    if (hour !in 0..23 || minute !in 0..59) return null
    val h = if (hour < 10) "0$hour" else "$hour"
    val m = if (minute < 10) "0$minute" else "$minute"
    return "$h:$m"
}

internal fun formatTime(time: LocalTime): String =
    hhmmText(time.hour, time.minute) ?: time.toString()

/**
 * 批量解析粘贴进来的作息表，一行一节。
 *
 * 容忍这些写法：`08:45-09:30`、`8:45-9:30`、`08:45 ~ 09:30`、`08:45－09:30`（全角）、
 * `0845-0930`；空行与 `#` 开头的行直接跳过，方便用户从网页整块粘贴过来。
 *
 * 返回的 [BulkParseResult.errors] 是「第 N 行：原因」，行号按用户看到的原始行算，
 * 因为他是照着那几行改的，报我们内部的索引没有意义。
 */
internal data class BulkParseResult(
    val sections: List<SectionTime>,
    val errors: List<String>
) {
    val ok: Boolean get() = errors.isEmpty() && sections.isNotEmpty()
}

internal fun parseSectionTable(text: String): BulkParseResult {
    val sections = mutableListOf<SectionTime>()
    val errors = mutableListOf<String>()
    // 统一各种破折号/波浪号：从网页复制过来经常是中文标点。
    val separators = charArrayOf('~', '～', '－', '—', '–', '至')
    text.lines().forEachIndexed { index, rawLine ->
        val line = rawLine.trim()
        if (line.isEmpty() || line.startsWith("#") || line.startsWith("//")) return@forEachIndexed
        var normalized = line
        separators.forEach { normalized = normalized.replace(it, '-') }
        // 空格分隔也算合法：「08:45 09:30」。
        if (!normalized.contains('-')) {
            val parts = normalized.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (parts.size == 2) normalized = parts.joinToString("-")
        }
        val parts = normalized.split('-', limit = 2)
        if (parts.size != 2) {
            errors += "第 ${index + 1} 行：找不到分隔符，请写成 08:45-09:30"
            return@forEachIndexed
        }
        val start = parseTime(parts[0])
        val end = parseTime(parts[1])
        when {
            start == null -> errors += "第 ${index + 1} 行：开始时间看不懂"
            end == null -> errors += "第 ${index + 1} 行：结束时间看不懂"
            !end.isAfter(start) -> errors += "第 ${index + 1} 行：结束时间必须晚于开始时间"
            else -> sections += SectionTime(formatTime(start), formatTime(end))
        }
    }
    if (sections.size > SectionTimes.MAX_SECTIONS) {
        errors += "一共 ${sections.size} 节，超过上限 ${SectionTimes.MAX_SECTIONS} 节"
    }
    return BulkParseResult(sections, errors)
}

/**
 * 批量录入作息。
 *
 * 为什么需要它：学习通接口返回的作息往往不是学校实际用的那套，
 * 而真实作息只出现在课表页上，用户只能抄。一节一节改要保存十几次，
 * 所以这里给一个多行输入框，一次贴完、一次写完。
 */
@Composable
internal fun SectionBulkEditorDialog(
    groupName: String,
    initial: List<SectionTime>,
    onDismiss: () -> Unit,
    onConfirm: (List<SectionTime>) -> Unit
) {
    val initialText = rememberSaveable(initial) {
        initial.joinToString("\n") { "${it.start}-${it.end}" }
    }
    var text by rememberSaveable(initial) { mutableStateOf(initialText) }
    val result = parseSectionTable(text)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("批量设置「$groupName」") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = "一行一节，写成 08:45-09:30。直接从课表页抄下来贴进来就行，" +
                        "空行和 # 开头的行会被忽略。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("每行一节") },
                    textStyle = MaterialTheme.typography.bodyMedium,
                    minLines = 6,
                    maxLines = 14,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                if (result.errors.isEmpty()) {
                    Text(
                        text = if (result.sections.isEmpty()) {
                            "还没有识别到任何一节。"
                        } else {
                            "识别到 ${result.sections.size} 节，保存后会整体替换这套作息。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    // 一次把所有问题都列出来，省得用户改一行、存一次、再被退回。
                    result.errors.take(6).forEach { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    if (result.errors.size > 6) {
                        Text(
                            text = "还有 ${result.errors.size - 6} 行有问题…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (result.ok) onConfirm(result.sections) },
                enabled = result.ok
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}
