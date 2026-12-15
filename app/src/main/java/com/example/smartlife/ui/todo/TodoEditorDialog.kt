package com.example.smartlife.ui.todo

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.smartlife.model.Course
import com.example.smartlife.model.TodoTask
import com.example.smartlife.ui.components.toDateText
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.UUID

/**
 * 新建 / 编辑待办的对话框。
 *
 * 用 AlertDialog 而不是 BottomSheet：项目里所有编辑弹窗都是 AlertDialog，
 * 这一处没必要引入第二种交互范式。内容偏高，所以正文整体可滚动。
 *
 * @param initial 传入 null 表示新建；传入已有待办表示编辑
 */
@Composable
fun TodoEditorDialog(
    initial: TodoTask?,
    courses: List<Course>,
    onDismiss: () -> Unit,
    onSave: (TodoTask) -> Unit
) {
    // 新建时就把 id 和 createdAt 定下来：保存时整体 copy 出去，
    // 编辑路径则原样沿用旧值，用户的「创建时间」不会被编辑动作刷新。
    val base = remember(initial) {
        initial ?: TodoTask(
            id = UUID.randomUUID().toString(),
            title = "",
            createdAt = System.currentTimeMillis()
        )
    }

    var title by rememberSaveable(base.id) { mutableStateOf(base.title) }
    var note by rememberSaveable(base.id) { mutableStateOf(base.note) }
    var hasTime by rememberSaveable(base.id) { mutableStateOf(base.dueAt != null) }
    // 日期存成 epochDay 的 Int：rememberSaveable 只接受简单类型，
    // LocalDate 塞进 Bundle 会在进程重建时崩。
    var dueEpochDay by rememberSaveable(base.id) {
        mutableIntStateOf(
            (base.dueAt?.toLocalDate() ?: LocalDate.now()).toEpochDay().toInt()
        )
    }
    var timeText by rememberSaveable(base.id) {
        mutableStateOf(base.dueAt?.let { hhmmOf(it) } ?: "08:00")
    }
    var leadMinutes by rememberSaveable(base.id) {
        mutableIntStateOf(base.remindMinutesBefore)
    }
    var showInTimetable by rememberSaveable(base.id) { mutableStateOf(base.showInTimetable) }
    var courseId by rememberSaveable(base.id) { mutableStateOf(base.courseId) }
    var courseName by rememberSaveable(base.id) { mutableStateOf(base.courseName) }

    var pickingDate by remember { mutableStateOf(false) }
    var courseMenuOpen by remember { mutableStateOf(false) }

    val parsedTime = if (hasTime) parseHhmm(timeText) else null
    val titleError = if (title.isBlank()) "请先写个标题。" else null
    val timeError = when {
        !hasTime -> null
        parsedTime == null -> "时间格式不对，请按 HH:mm 填，例如 08:30。"
        else -> null
    }
    val canSave = titleError == null && timeError == null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "新建待办" else "编辑待办") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("标题") },
                    singleLine = true,
                    isError = titleError != null,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("备注（可选）") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = "设置时间", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            text = "不设时间也能当备忘，只是不会提醒。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = hasTime, onCheckedChange = { hasTime = it })
                }

                if (hasTime) {
                    Spacer(Modifier.height(10.dp))
                    TextButton(onClick = { pickingDate = true }) {
                        Text("日期：${LocalDate.ofEpochDay(dueEpochDay.toLong()).toDateText()}")
                    }
                    OutlinedTextField(
                        value = timeText,
                        onValueChange = { timeText = it },
                        label = { Text("时间 HH:mm") },
                        singleLine = true,
                        isError = timeError != null,
                        modifier = Modifier.width(180.dp)
                    )

                    Spacer(Modifier.height(14.dp))
                    Text(text = "提醒", style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(4.dp))
                    // 8 个选项一行放不下，横向滚动比换行更省纵向空间。
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        for (choice in TodoTask.LEAD_CHOICES) {
                            FilterChip(
                                selected = leadMinutes == choice,
                                onClick = { leadMinutes = choice },
                                label = { Text(leadChipText(choice)) }
                            )
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = "显示在课表", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            text = if (hasTime) {
                                "开着的话，课表周视图里会在这个时间点画一条待办。"
                            } else {
                                "要先设置时间才能显示在课表。"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    // 没有时间就没有落点，开关置灰而不是选了再静默失效。
                    Switch(
                        checked = showInTimetable && hasTime,
                        onCheckedChange = { showInTimetable = it },
                        enabled = hasTime
                    )
                }

                if (courses.isNotEmpty()) {
                    Spacer(Modifier.height(14.dp))
                    Text(text = "关联课程（可选）", style = MaterialTheme.typography.bodyLarge)
                    Box {
                        TextButton(onClick = { courseMenuOpen = true }) {
                            Text(
                                if (courseName.isBlank()) "不关联"
                                else courseName
                            )
                        }
                        DropdownMenu(
                            expanded = courseMenuOpen,
                            onDismissRequest = { courseMenuOpen = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("不关联") },
                                onClick = {
                                    courseId = ""
                                    courseName = ""
                                    courseMenuOpen = false
                                }
                            )
                            for (course in courses) {
                                DropdownMenuItem(
                                    text = { Text(course.name) },
                                    onClick = {
                                        courseId = course.id
                                        courseName = course.name
                                        courseMenuOpen = false
                                    }
                                )
                            }
                        }
                    }
                }

                val shownError = titleError ?: timeError
                if (shownError != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = shownError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = canSave,
                onClick = {
                    val due: LocalDateTime? =
                        if (hasTime && parsedTime != null) {
                            LocalDateTime.of(LocalDate.ofEpochDay(dueEpochDay.toLong()), parsedTime)
                        } else {
                            null
                        }
                    onSave(
                        base.copy(
                            title = title.trim(),
                            note = note.trim(),
                            dueAt = due,
                            remindMinutesBefore = leadMinutes,
                            courseId = courseId,
                            courseName = courseName,
                            // 没时间就一定不进课表，避免存出一条永远画不出来的记录。
                            showInTimetable = hasTime && showInTimetable
                        )
                    )
                }
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )

    if (pickingDate) {
        TodoDatePicker(
            initialEpochDay = dueEpochDay,
            onDismiss = { pickingDate = false },
            onPick = { day ->
                dueEpochDay = day
                pickingDate = false
            }
        )
    }
}

/** 日期选择：沿用设置页开学日期那一套 M3 DatePicker。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TodoDatePicker(
    initialEpochDay: Int,
    onDismiss: () -> Unit,
    onPick: (Int) -> Unit
) {
    // DatePicker 用的是 UTC 当天零点的毫秒，换算时必须也按 UTC 走，
    // 否则东八区会把选中的日期整体前移一天。
    val initialMillis = LocalDate.ofEpochDay(initialEpochDay.toLong())
        .atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli()
        ?: System.currentTimeMillis()
    val state = rememberDatePickerState(initialSelectedDateMillis = initialMillis)

    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    state.selectedDateMillis?.let { millis ->
                        val picked = Instant.ofEpochMilli(millis)
                            .atZone(ZoneOffset.UTC).toLocalDate()
                        onPick(picked.toEpochDay().toInt())
                    }
                }
            ) { Text("确定") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    ) {
        DatePicker(state = state, showModeToggle = false)
    }
}

/** 提醒选项的 chip 文案（比列表里的完整说法更短）。 */
private fun leadChipText(minutes: Int): String = when {
    minutes == TodoTask.REMIND_NONE -> "不提醒"
    minutes <= 0 -> "到点提醒"
    else -> "提前 $minutes 分钟"
}

/** 把已有待办的时间回填到输入框。手写补零，不用 String.format。 */
private fun hhmmOf(due: LocalDateTime): String {
    val h = due.hour
    val m = due.minute
    return "${if (h < 10) "0" else ""}$h:${if (m < 10) "0" else ""}$m"
}
