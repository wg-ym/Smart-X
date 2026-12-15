package com.example.smartlife.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.smartlife.chaoxing.LoginActivity
import com.example.smartlife.model.AppearanceSettings
import com.example.smartlife.ui.appearance.AppearanceActions
import com.example.smartlife.ui.appearance.AppearanceScreen
import com.example.smartlife.ui.appearance.GlassBottomBar
import com.example.smartlife.ui.components.rememberNow
import com.example.smartlife.ui.detail.CourseDetailScreen
import com.example.smartlife.ui.progress.ProgressActions
import com.example.smartlife.ui.progress.ProgressScreen
import com.example.smartlife.ui.schedule.ScheduleScreen
import com.example.smartlife.ui.settings.SettingsActions
import com.example.smartlife.ui.settings.SettingsScreen
import com.example.smartlife.ui.todo.TodoActions
import com.example.smartlife.ui.todo.TodoScreen

/** 底部四个 tab。 */
internal enum class AppTab(val label: String) {
    Schedule("课表"),
    Todo("待办"),
    Progress("进度"),
    Settings("设置")
}

/**
 * 用进程内 WebView 打开学习通页面。
 *
 * 不能用 ACTION_VIEW 丢给系统浏览器：作业/考试地址里的 enc/openc 依赖
 * `.chaoxing.com` 域下的登录 Cookie，外部浏览器会直接回「无权限的操作」。
 */
private fun openStudyPage(context: android.content.Context, url: String, title: String) {
    if (url.isBlank()) return
    runCatching { context.startActivity(com.example.smartlife.ui.web.WebPageActivity.intent(context, url, title)) }
}

/**
 * 拼出学习通的课程首页地址。
 *
 * 用 `stucoursemiddle` 这个入口而不是直接拼 `mycourse/stu`：后者不带 `enc` 只会
 * 返回一个 633 字节的空页，而 `stucoursemiddle` 会 302 到带 `enc` 的真首页。
 * 缺 clazzId/cpi 时退回课程列表页，至少让用户能看到自己的课。
 */
private fun studyCourseUrl(course: com.example.smartlife.model.CourseProgress): String {
    if (course.courseId.isBlank()) return "https://mooc2-ans.chaoxing.com/visit/interaction"
    if (course.clazzId.isBlank() || course.cpi.isBlank()) {
        return "https://mooc1.chaoxing.com/visit/stucoursemiddle?courseid=" + course.courseId
    }
    return "https://mooc1.chaoxing.com/visit/stucoursemiddle?courseid=" + course.courseId +
        "&clazzid=" + course.clazzId + "&cpi=" + course.cpi + "&ismooc2=1&v=2"
}

/**
 * App 的根界面。
 *
 * 导航刻意保持简单：没有 navigation-compose，
 * 底部 tab 用一个 rememberSaveable 的状态 + when 切换，
 * 课程详情用 detailCourseId 这个内部状态覆盖成全屏页。
 */
@Composable
fun AppRoot(viewModel: AppViewModel = viewModel()) {
    val context = LocalContext.current
    val data by viewModel.data.collectAsStateWithLifecycle()
    val isLoggedIn by viewModel.isLoggedIn.collectAsStateWithLifecycle()
    val userName by viewModel.userName.collectAsStateWithLifecycle()
    val syncState by viewModel.syncState.collectAsStateWithLifecycle()
    val exportState by viewModel.exportState.collectAsStateWithLifecycle()
    val progressState by viewModel.progressState.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()

    var tab by rememberSaveable { mutableStateOf(AppTab.Schedule) }
    var detailCourseId by rememberSaveable { mutableStateOf<String?>(null) }
    // 外观页和详情页一样做成全屏覆盖，理由相同：设置项太多，塞进底部 tab 里会挤成一团。
    var showAppearance by rememberSaveable { mutableStateOf(false) }

    val snackbarHostState = remember { SnackbarHostState() }

    // 登录走独立的 Activity，回来时 resultCode == RESULT_OK 表示 Cookie 已写入。
    val loginLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        viewModel.onLoginResult(result.resultCode)
    }
    val launchLogin: () -> Unit = {
        runCatching { loginLauncher.launch(LoginActivity.intent(context)) }
            .onFailure { /* 登录页启动失败时不影响其余界面 */ }
    }

    // 首次进入：刷新登录态，必要时自动同步一次；顺便静默查一次更新（没有新版本就不出声）。
    LaunchedEffect(Unit) {
        viewModel.refreshLoginState()
        viewModel.autoSyncIfNeeded()
        viewModel.autoCheckUpdateIfNeeded()
    }

    // 同步结果统一用 snackbar 反馈，读完就把状态消费掉，避免重复弹出。
    LaunchedEffect(syncState) {
        when (val state = syncState) {
            is SyncUiState.Success -> {
                snackbarHostState.showSnackbar(state.message)
                viewModel.consumeSyncState()
            }

            is SyncUiState.Failure -> {
                snackbarHostState.showSnackbar(state.message)
                viewModel.consumeSyncState()
            }

            SyncUiState.NeedLogin -> {
                snackbarHostState.showSnackbar("学习通登录已失效，请重新登录")
                viewModel.consumeSyncState()
            }

            SyncUiState.Idle, SyncUiState.Syncing -> Unit
        }
    }

    val syncing = syncState is SyncUiState.Syncing
    val onSync: () -> Unit = { viewModel.syncNow() }

    // 课程进度抓取要真的开 WebView 翻页面，必须拿前台 Activity。
    val activityContext = remember(context) {
        var cursor: android.content.Context? = context
        while (cursor is android.content.ContextWrapper && cursor !is Activity) {
            cursor = cursor.baseContext
        }
        cursor as? Activity ?: context
    }
    val progressBusy = progressState is ProgressUiState.Progressing
    val onSyncProgress: () -> Unit = { viewModel.syncProgress(activityContext) }

    // 进度抓取的结果也用 snackbar 报一次：它要等几十秒，静默结束用户会以为没反应。
    LaunchedEffect(progressState) {
        when (val state = progressState) {
            is ProgressUiState.Success -> {
                val base = if (state.courseCount > 0) {
                    "已抓取 ${state.courseCount} 门课：${state.workCount} 条作业、${state.examCount} 场考试"
                } else {
                    "抓取完成，但没读到课程"
                }
                snackbarHostState.showSnackbar(
                    if (state.warning.isNullOrBlank()) base else "$base（${state.warning}）"
                )
                viewModel.consumeProgressState()
            }

            is ProgressUiState.Failure -> {
                snackbarHostState.showSnackbar(state.message)
                viewModel.consumeProgressState()
            }

            ProgressUiState.Idle, is ProgressUiState.Progressing -> Unit
        }
    }

    // 详情页是全屏覆盖，系统返回键要回到列表，而不是直接退出 App。
    val closeDetail: () -> Unit = { detailCourseId = null }
    BackHandler(enabled = detailCourseId != null, onBack = closeDetail)
    // 外观页同理：返回键先关它，否则一按就退出整个 App。
    val closeAppearance: () -> Unit = { showAppearance = false }
    BackHandler(enabled = showAppearance, onBack = closeAppearance)

    if (showAppearance) {
        AppearanceScreen(
            appearance = data.appearance,
            actions = AppearanceActions(
                onAppearanceChange = { viewModel.setAppearance(it) },
                onReset = { viewModel.setAppearance(AppearanceSettings()) }
            ),
            onBack = closeAppearance
        )
        return
    }

    val openedCourseId = detailCourseId
    if (openedCourseId != null) {
        // 详情页做成全屏，盖住底部导航。
        CourseDetailScreen(
            courseId = openedCourseId,
            data = data,
            onBack = closeDetail,
            onChangeLeadMinutes = { courseIdValue, minutes ->
                viewModel.setCourseLeadMinutes(courseIdValue, minutes)
            }
        )
        return
    }

    Scaffold(
        // 必须透明：默认是 colorScheme.background（不透明），会把 MainActivity 里
        // 铺在更外层的背景图整块盖住，液态玻璃也就没有东西可透。
        containerColor = Color.Transparent,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            // 换成悬浮的液态玻璃胶囊：标准 NavigationBar 是通栏实色，
            // 会整块盖住背景图，和「液态玻璃」这个卖点冲突。
            GlassBottomBar(
                items = AppTab.entries.map { it.label },
                selectedIndex = tab.ordinal,
                onSelect = { index -> tab = AppTab.entries[index] }
            )
        }
    ) { innerPadding ->
        Column(modifier = Modifier.padding(innerPadding)) {
            when (tab) {
                AppTab.Schedule -> ScheduleScreen(
                    data = data,
                    isLoggedIn = isLoggedIn,
                    syncing = syncing,
                    onSync = onSync,
                    onLogin = launchLogin,
                    onOpenCourse = { detailCourseId = it }
                )

                AppTab.Todo -> TodoScreen(
                    data = data,
                    isLoggedIn = isLoggedIn,
                    now = rememberNow(),
                    onLogin = launchLogin,
                    onOpenCourse = { detailCourseId = it },
                    onGoSchedule = { tab = AppTab.Schedule },
                    actions = TodoActions(
                        onSave = { viewModel.saveTodo(it) },
                        onToggleDone = { id, done -> viewModel.setTodoDone(id, done) },
                        onDelete = { viewModel.deleteTodo(it) },
                        onClearDone = { viewModel.clearDoneTodos() }
                    )
                )

                AppTab.Progress -> ProgressScreen(
                    data = data,
                    isLoggedIn = isLoggedIn,
                    now = rememberNow(),
                    syncing = progressBusy,
                    onSync = onSyncProgress,
                    onLogin = launchLogin,
                    onOpenTask = { url -> openStudyPage(context, url, "作业详情") },
                    onGoTodo = { tab = AppTab.Todo },
                    // 进度页里的课一律打开学习通的课程网页，**不要**按 courseId 去匹配本地课表。
                    // 之前是「本地课表里有这门课 → 跳本地详情页」，真机反馈两个问题：
                    // 一是纯线上课没有排课，点了完全没反应；二是更糟的，
                    // 点「大学生健康教育」却显示了另一门课的课表 —— courseId 撞上本地某门课，
                    // 用户看到的是完全不同的一门课，比没反应更容易误导。
                    // 进度页的数据本来就是从学习通抓回来的，点它就该回到学习通去看。
                    // 本地课表的详情页仍然从「课表」页进。
                    actions = ProgressActions(
                        onOpenCourse = { course ->
                            openStudyPage(
                                context,
                                studyCourseUrl(course),
                                course.name.ifBlank { "课程" }
                            )
                        }
                    )
                )

                AppTab.Settings -> SettingsScreen(
                    data = data,
                    isLoggedIn = isLoggedIn,
                    userName = userName,
                    syncing = syncing,
                    exportState = exportState,
                    updateState = updateState,
                    actions = SettingsActions(
                        onLogin = launchLogin,
                        onLogout = { viewModel.logout() },
                        onSync = onSync,
                        onExportRaw = { viewModel.exportRawData() },
                        onShareRawDump = { path -> viewModel.shareRawDump(path) },
                        onDismissExport = { viewModel.consumeExportState() },
                        onReminderEnabledChange = { viewModel.setReminderEnabled(it) },
                        onDefaultLeadChange = { viewModel.setDefaultLeadMinutes(it) },
                        onSoundChange = { viewModel.setReminderSound(it) },
                        onVibrateChange = { viewModel.setReminderVibrate(it) },
                        onTermStartChange = { viewModel.setTermStart(it) },
                        onTotalWeeksChange = { viewModel.setTotalWeeks(it) },
                        onSectionTimeChange = { groupId, index, start, end ->
                            viewModel.setGroupSectionTime(groupId, index, start, end)
                        },
                        onSectionCountChange = { groupId, count ->
                            viewModel.setSectionCount(groupId, count)
                        },
                        onSessionGroupChange = { courseId, groupId ->
                            viewModel.setSessionGroup(courseId, groupId)
                        },
                        onSessionGroupChangeByKey = { key, groupId ->
                            viewModel.setSessionGroupByKey(key, groupId)
                        },
                        onResetSections = { viewModel.resetSections() },
                        onSectionBulkChange = { groupId, sections ->
                            viewModel.setGroupSections(groupId, sections)
                        },
                        onOpenAppearance = { showAppearance = true },
                        onCheckUpdate = { viewModel.checkUpdate() },
                        onDownloadUpdate = { viewModel.downloadUpdate() },
                        onInstallUpdate = { path -> viewModel.installUpdate(path) },
                        onDismissUpdate = { viewModel.consumeUpdateState() }
                    )
                )
            }
        }
    }
}
