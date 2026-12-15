package com.example.smartlife.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.smartlife.model.AppData
import com.example.smartlife.model.AppearancePresets
import com.example.smartlife.model.SectionGroup
import com.example.smartlife.model.SectionTimes
import com.example.smartlife.ui.ExportUiState
import com.example.smartlife.ui.UpdateUiState
import com.example.smartlife.ui.components.LabeledRow
import com.example.smartlife.ui.components.LeadMinuteChips
import com.example.smartlife.ui.components.SectionCard
import com.example.smartlife.ui.components.TitleBar
import com.example.smartlife.ui.components.formatSyncTime
import com.example.smartlife.ui.components.leadMinutesText
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * 学习通个人中心侧栏里那些并不是姓名的导航标题。
 *
 * 抓「当前账号」时如果抓到这些词，说明拿错了 DOM 节点，
 * 当成没有名字处理，让界面回退到「已登录」，比显示「当前账号 首页」好得多。
 */
private val ACCOUNT_NAME_BLACKLIST = setOf(
    "首页", "学习通", "个人空间", "个人中心", "登录", "消息", "通知", "我的"
)

/**
 * 设置页。
 *
 * 卡片顺序：学习通账号 → 课表同步 → 提醒 → 学期 → 作息时间表 →
 * 按课程指定作息（只有多套作息时才出现）→ 关于。
 *
 * 所有事件都走 [actions]，形参里不再平铺一堆 lambda。
 */
@Composable
fun SettingsScreen(
    data: AppData,
    isLoggedIn: Boolean,
    userName: String,
    syncing: Boolean,
    exportState: ExportUiState,
    updateState: UpdateUiState,
    actions: SettingsActions
) {
    val context = LocalContext.current

    // 进入设置页时请求通知权限：Android 13+ 才需要运行时申请。
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { /* 用户拒绝也没关系，界面照常可用，只是提醒可能不响 */ }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    var showLogoutDialog by rememberSaveable { mutableStateOf(false) }
    var showDatePicker by rememberSaveable { mutableStateOf(false) }

    // 正在编辑哪一套作息的哪一节；groupId + index 两个都要存，
    // 否则在 A 套里点开对话框、切到 B 套再保存，会写错到 B 套的同一下标上。
    var editingGroupId by rememberSaveable { mutableStateOf<String?>(null) }
    var editingSectionIndex by rememberSaveable { mutableStateOf(-1) }

    // 减少节数的二次确认：记住是哪一套、要减到几节。
    var pendingDecreaseGroupId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingDecreaseCount by rememberSaveable { mutableStateOf(-1) }

    // 正在给哪一项选作息（rowKey）。
    var pickingRowKey by rememberSaveable { mutableStateOf<String?>(null) }

    // 批量录入作息：非 null 表示正在编辑哪一套。
    var bulkGroupId by rememberSaveable { mutableStateOf<String?>(null) }

    var selectedGroupId by rememberSaveable { mutableStateOf(SectionTimes.DEFAULT_GROUP_ID) }

    val groups: List<SectionGroup> = remember(data.sections, data.sectionGroups) {
        data.allSectionGroups()
    }
    // 选中的那套可能因为重新同步而消失，退回到第一套，避免整块区域空白。
    val activeGroup = groups.firstOrNull { it.id == selectedGroupId } ?: groups.first()
    val activeSections = remember(activeGroup) { sectionsOf(activeGroup) }

    val targets = remember(data.courses, data.sessions, data.sectionGroups) {
        buildGroupTargets(data)
    }
    // 只有一套作息时，「按课程指定作息」没有任何可选目标，整张卡片不显示。
    val multiGroup = groups.size > 1

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 0.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { TitleBar(title = "设置") }

        // ---- 1. 学习通账号 ----
        item {
            SectionCard(title = "学习通账号") {
                if (isLoggedIn) {
                    LabeledRow(
                        label = "当前账号",
                        value = resolvedAccountName(data.accountName, userName)
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { showLogoutDialog = true }) {
                        Text("退出登录")
                    }
                } else {
                    Text(
                        text = "还没有登录。登录后 App 才能读取你的课表。账号密码只在登录页的 WebView 里输入，App 不保存明文密码。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = actions.onLogin) { Text("登录学习通") }
                }
            }
        }

        // ---- 2. 课表同步 ----
        item {
            SectionCard(title = "课表同步") {
                LabeledRow(
                    label = "最后同步",
                    value = if (data.lastSyncAt <= 0L) "从未同步" else formatSyncTime(data.lastSyncAt)
                )
                LabeledRow(
                    label = "数据来源",
                    value = data.syncSource.ifBlank { "未知" }
                )
                LabeledRow(
                    label = "课程数量",
                    value = "${data.courses.size} 门 / ${data.sessions.size} 段"
                )
                // 校区是从每节课的 extend 字段里读出来的。写在这里用户才能确认
                // 「到底有没有识别到校区」，而不是只能靠课表上有几个作息来判断。
                val campuses = data.sessions.mapNotNull { it.campus?.takeIf { c -> c.isNotBlank() } }
                    .distinct()
                LabeledRow(
                    label = "识别到校区",
                    value = campuses.joinToString(" / ").ifBlank { "未识别到" }
                )
                Spacer(Modifier.height(12.dp))
                Button(onClick = actions.onSync, enabled = isLoggedIn && !syncing) {
                    Text(if (syncing) "正在同步…" else "立即同步")
                }
                if (!isLoggedIn) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "登录后才能同步。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                ExportBlock(
                    isLoggedIn = isLoggedIn,
                    exportState = exportState,
                    onExportRaw = actions.onExportRaw,
                    onShareRawDump = actions.onShareRawDump,
                    onDismissExport = actions.onDismissExport
                )
            }
        }

        // ---- 3. 提醒 ----
        item {
            SectionCard(title = "提醒") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("上课提醒", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            text = "关闭后不会再收到课前提醒",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = data.reminder.enabled,
                        onCheckedChange = actions.onReminderEnabledChange
                    )
                }

                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(Modifier.height(12.dp))

                Text(
                    text = "默认提前量：${leadMinutesText(data.reminder.defaultLeadMinutes)}",
                    style = MaterialTheme.typography.bodyLarge
                )
                Spacer(Modifier.height(8.dp))
                LeadMinuteChips(
                    selected = data.reminder.defaultLeadMinutes,
                    defaultMinutes = data.reminder.defaultLeadMinutes,
                    allowDefault = false,
                    // 默认值本身就是具体分钟数，取消选择没有意义，这里忽略 null。
                    onSelect = { minutes ->
                        if (minutes != null) actions.onDefaultLeadChange(minutes)
                    }
                )

                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "响铃",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Switch(
                        checked = data.reminder.sound,
                        onCheckedChange = actions.onSoundChange
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "震动",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Switch(
                        checked = data.reminder.vibrate,
                        onCheckedChange = actions.onVibrateChange
                    )
                }
            }
        }

        // ---- 4. 学期 ----
        item {
            SectionCard(title = "学期") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { showDatePicker = true }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "开学日期",
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = data.termStart?.toString() ?: "未设置",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Text(
                    text = "开学日期用来算「第几周」，也决定哪些课本周要上。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "总周数",
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = { actions.onTotalWeeksChange(data.totalWeeks - 1) },
                        enabled = data.totalWeeks > 1
                    ) { Text("－") }
                    Text(
                        text = "${data.totalWeeks} 周",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium
                    )
                    TextButton(
                        onClick = { actions.onTotalWeeksChange(data.totalWeeks + 1) },
                        enabled = data.totalWeeks < 30
                    ) { Text("＋") }
                }

                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = actions.onResetSections) {
                    Text("恢复默认作息")
                }
            }
        }

        // ---- 5. 作息时间表（可多套） ----
        item {
            SectionCard(title = "作息时间表") {
                Text(
                    text = if (multiGroup) {
                        "不同校区上课时间不同。先选一套作息，再点任意一节改时间；节数也可以增减。"
                    } else {
                        "不同学校作息不同。点任意一节可以改开始和结束时间，节数也可以增减。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))

                SectionGroupSelector(
                    groups = groups,
                    selectedId = activeGroup.id,
                    onSelect = { selectedGroupId = it }
                )
                if (multiGroup) Spacer(Modifier.height(8.dp))

                SectionCountRow(
                    count = activeSections.size,
                    onDecrease = {
                        val target = activeSections.size - 1
                        if (target >= SectionTimes.MIN_SECTIONS) {
                            val beyond = sessionsBeyondCount(data, activeGroup.id, target)
                            if (beyond > 0) {
                                // 有课被挤出新节数，必须先让用户知情再改。
                                pendingDecreaseGroupId = activeGroup.id
                                pendingDecreaseCount = target
                            } else {
                                actions.onSectionCountChange(activeGroup.id, target)
                            }
                        }
                    },
                    onIncrease = {
                        val target = activeSections.size + 1
                        if (target <= SectionTimes.MAX_SECTIONS) {
                            actions.onSectionCountChange(activeGroup.id, target)
                        }
                    }
                )

                Spacer(Modifier.height(4.dp))
                activeSections.forEachIndexed { index, section ->
                    if (index > 0) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .clickable {
                                editingGroupId = activeGroup.id
                                editingSectionIndex = index
                            }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "第 ${index + 1} 节",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "${section.start} - ${section.end}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    text = "共 ${activeSections.size} 节（最多 ${SectionTimes.MAX_SECTIONS} 节）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // 一节一节改太慢：真实作息往往只能从课表页抄，
                // 给一个能整块粘贴的入口，一次贴完写完。
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { bulkGroupId = activeGroup.id }) {
                    Text("批量粘贴作息")
                }
            }
        }

        // ---- 6. 按课程指定作息（只有多套作息时才出现） ----
        if (multiGroup) {
            item {
                SectionCard(title = "按课程指定作息") {
                    Text(
                        text = "默认跟随「默认作息」。某个校区的课时间不一样时，在这里单独指定。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    if (targets.isEmpty()) {
                        Text(
                            text = "还没有课程。同步课表后再来设置。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    targets.forEachIndexed { index, target ->
                        if (index > 0) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { pickingRowKey = target.rowKey }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = target.courseName,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    text = target.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = groupDisplayName(data, groups, target),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }

        // ---- 7. 外观 ----
        item {
            SectionCard(title = "外观") {
                val appearance = data.appearance
                Text(
                    text = "主题色、液态玻璃、背景图都在这里调。改完立刻生效，不用重启。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                LabeledRow(label = "主题色", value = AppearancePresets.nameOf(appearance.presetId))
                LabeledRow(
                    label = "液态玻璃",
                    value = if (appearance.glassEnabled) "已开启" else "已关闭"
                )
                LabeledRow(
                    label = "背景图",
                    value = if (appearance.backgroundImagePath == null) "未设置" else "已设置"
                )
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = actions.onOpenAppearance) {
                    Text("自定义外观")
                }
            }
        }

        // ---- 8. 关于 ----
        item {
            SectionCard(title = "关于") {
                Text(
                    text = "课程进度、作业清单与考试安排需要到「进度」页手动同步一次。未交作业和未结束的考试会在截止前 1 天与前 2 小时各提醒一次。",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(8.dp))
                LabeledRow(label = "版本", value = appVersion())
                // 功能范围这几个词串起来比一行宽，「标签左 + 数值右」的排版会把它折到第二行、
                // 且右对齐后单独一个「进度」孤零零挂在右边（真机截图里就是这样）。
                // 这里改成上下两行，标签在上、内容在下，换行也读得顺。
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "功能范围",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "登录 · 课表 · 课前提醒 · 待办 · 进度",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "每次启动 App 会自动检查一次更新；有新版本才会在这里提示，没有就不出声。也可以随时点下面的按钮手动检查。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp)
                )
                UpdateBlock(updateState = updateState, actions = actions)
            }
        }
    }

    // ---------------- 对话框 ----------------

    if (showLogoutDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutDialog = false },
            title = { Text("退出登录") },
            text = {
                Text("退出后会清空本机保存的课表与提醒设置，下次登录需要重新同步。确定退出吗？")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showLogoutDialog = false
                        actions.onLogout()
                    }
                ) { Text("确定退出") }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutDialog = false }) { Text("取消") }
            }
        )
    }

    if (showDatePicker) {
        TermStartDatePicker(
            initial = data.termStart,
            onDismiss = { showDatePicker = false },
            onConfirm = { date ->
                showDatePicker = false
                actions.onTermStartChange(date)
            }
        )
    }

    val decreaseGroupId = pendingDecreaseGroupId
    if (decreaseGroupId != null && pendingDecreaseCount >= 0) {
        val affected = sessionsBeyondCount(data, decreaseGroupId, pendingDecreaseCount)
        if (affected <= 0) {
            // 期间数据变了（例如重新同步后那几门课没了），不必再打扰用户。
            pendingDecreaseGroupId = null
            pendingDecreaseCount = -1
        } else {
            DecreaseSectionsDialog(
                newCount = pendingDecreaseCount,
                affectedCount = affected,
                onDismiss = {
                    pendingDecreaseGroupId = null
                    pendingDecreaseCount = -1
                },
                onConfirm = {
                    actions.onSectionCountChange(decreaseGroupId, pendingDecreaseCount)
                    pendingDecreaseGroupId = null
                    pendingDecreaseCount = -1
                }
            )
        }
    }

    val editGroupId = editingGroupId
    val editIndex = editingSectionIndex
    if (editGroupId != null && editIndex >= 0) {
        val editGroup = groups.firstOrNull { it.id == editGroupId }
        val section = editGroup?.let { sectionsOf(it).getOrNull(editIndex) }
        if (section != null) {
            SectionTimeEditor(
                sectionNumber = editIndex + 1,
                initial = section,
                onDismiss = {
                    editingGroupId = null
                    editingSectionIndex = -1
                },
                onConfirm = { start, end ->
                    val groupId = editGroupId
                    editingGroupId = null
                    editingSectionIndex = -1
                    actions.onSectionTimeChange(groupId, editIndex, start, end)
                }
            )
        } else {
            // 这套作息被删掉或节数变少了，直接收掉对话框。
            editingGroupId = null
            editingSectionIndex = -1
        }
    }

    val bulkId = bulkGroupId
    if (bulkId != null) {
        val bulkGroup = groups.firstOrNull { it.id == bulkId }
        if (bulkGroup != null) {
            SectionBulkEditorDialog(
                groupName = bulkGroup.name,
                initial = sectionsOf(bulkGroup),
                onDismiss = { bulkGroupId = null },
                onConfirm = { list ->
                    bulkGroupId = null
                    actions.onSectionBulkChange(bulkId, list)
                }
            )
        } else {
            bulkGroupId = null
        }
    }

    val pickKey = pickingRowKey
    if (pickKey != null) {
        val target = targets.firstOrNull { it.rowKey == pickKey }
        if (target != null) {
            SessionGroupPickerDialog(
                title = target.courseName,
                currentGroupId = target.groupId,
                groups = groups,
                onDismiss = { pickingRowKey = null },
                onPick = { groupId ->
                    pickingRowKey = null
                    val sessionKey = target.sessionKey
                    if (sessionKey != null) {
                        actions.onSessionGroupChangeByKey(sessionKey, groupId)
                    } else {
                        actions.onSessionGroupChange(target.courseId, groupId)
                    }
                }
            )
        } else {
            pickingRowKey = null
        }
    }
}

/**
 * 「导出同步原始数据」区块。
 *
 * 这个功能的用途是把真实的课表响应发给开发者核对字段名，
 * 所以文案里要写清「含个人信息、只在本机」，让用户自己决定要不要发出去。
 */
@Composable
private fun ExportBlock(
    isLoggedIn: Boolean,
    exportState: ExportUiState,
    onExportRaw: () -> Unit,
    onShareRawDump: (String) -> Unit,
    onDismissExport: () -> Unit
) {
    val exporting = exportState is ExportUiState.Exporting
    val done = exportState as? ExportUiState.Done
    val failure = (exportState as? ExportUiState.Failed)?.message

    Spacer(Modifier.height(12.dp))
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Spacer(Modifier.height(12.dp))

    OutlinedButton(
        onClick = onExportRaw,
        enabled = isLoggedIn && !exporting
    ) {
        Text(if (exporting) "正在导出…" else "导出同步原始数据")
    }
    Spacer(Modifier.height(6.dp))
    Text(
        text = "会把你账号的课表响应原样存成文件，包含个人信息，只保存在本机，不会自动上传。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )

    if (done != null) {
        Spacer(Modifier.height(8.dp))
        Text(
            text = "已导出：${fileNameOf(done.filePath)}（${sizeText(done.byteCount)}）",
            style = MaterialTheme.typography.bodyMedium
        )
        // requestCount 对用户没意义，只在抓了 0 个请求时提示可能失败了。
        if (done.requestCount <= 0) {
            Text(
                text = "没有抓到任何课表请求，文件可能是空的，可以先同步一次再导出。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        TextButton(onClick = { onShareRawDump(done.filePath) }) { Text("分享文件") }
    }

    if (failure != null) {
        Spacer(Modifier.height(8.dp))
        Text(
            text = failure,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error
        )
        TextButton(onClick = onDismissExport) { Text("知道了") }
    }
}

/** 开学日期选择：Compose M3 DatePicker。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TermStartDatePicker(
    initial: LocalDate?,
    onDismiss: () -> Unit,
    onConfirm: (LocalDate?) -> Unit
) {
    val initialMillis = initial
        ?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli()
        ?: System.currentTimeMillis()
    val state = rememberDatePickerState(initialSelectedDateMillis = initialMillis)

    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    val millis = state.selectedDateMillis
                    val picked = millis?.let {
                        Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()
                    }
                    onConfirm(picked)
                }
            ) { Text("确定") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { onConfirm(null) }) { Text("清除") }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        }
    ) {
        DatePicker(state = state, showModeToggle = false)
    }
}

/**
 * 当前账号的显示名。
 *
 * 优先用同步时抓到的姓名；抓不到（或抓到的是导航标题）再用登录态里的名字；
 * 两者都不可用就显示「已登录」——比显示 Cookie 里的数字或「首页」体面。
 */
private fun resolvedAccountName(accountName: String, userName: String): String {
    val fromData = accountName.trim().takeIf {
        it.isNotEmpty() && it !in ACCOUNT_NAME_BLACKLIST
    }
    if (fromData != null) return fromData
    val fromSession = userName.trim().takeIf {
        it.isNotEmpty() && it !in ACCOUNT_NAME_BLACKLIST
    }
    return fromSession ?: "已登录"
}

/** 从完整路径里取文件名，取不到就原样显示。 */
private fun fileNameOf(path: String): String {
    val trimmed = path.trim()
    if (trimmed.isEmpty()) return "未知文件"
    val index = trimmed.lastIndexOfAny(charArrayOf('/', '\\'))
    return if (index >= 0 && index < trimmed.lastIndex) trimmed.substring(index + 1) else trimmed
}

/** 文件大小文案。手算，不用跟随 Locale 的格式化。 */
private fun sizeText(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024L
    return if (kb < 1024L) "$kb KB" else "${kb / 1024L} MB"
}

/** 版本号取自 BuildConfig，取不到就显示未知。 */
private fun appVersion(): String = runCatching {
    val clazz = Class.forName("com.example.smartlife.BuildConfig")
    val name = clazz.getField("VERSION_NAME").get(null) as? String
    val code = clazz.getField("VERSION_CODE").get(null)
    if (name.isNullOrBlank()) "未知" else "$name ($code)"
}.getOrDefault("未知")
