package com.example.smartlife.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.smartlife.chaoxing.TimetableSync
import com.example.smartlife.data.AppDataCodec
import com.example.smartlife.di.ServiceLocator
import com.example.smartlife.model.AppData
import com.example.smartlife.model.AppearanceSettings
import com.example.smartlife.model.ReminderSettings
import com.example.smartlife.model.SectionTime
import com.example.smartlife.model.SectionTimes
import com.example.smartlife.model.SyncResult
import com.example.smartlife.model.TodoTask
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 同步过程的界面状态。
 *
 * Idle     —— 什么都没发生（或已把结果消费掉）
 * Syncing  —— 正在抓取
 * Success  —— 成功，message 里带「更新了几门课」之类的说明
 * Failure  —— 失败，message 是给用户看的中文原因
 * NeedLogin—— Cookie 失效，需要重新登录
 */
sealed interface SyncUiState {
    data object Idle : SyncUiState
    data object Syncing : SyncUiState
    data class Success(val message: String) : SyncUiState
    data class Failure(val message: String) : SyncUiState
    data object NeedLogin : SyncUiState
}

/**
 * 「导出同步原始数据」的界面状态。
 *
 * 这个功能的用途是让用户把真实的课表响应发回给开发者核对字段名，
 * 所以文件只写在本机私有目录，绝不自动上传。
 */
sealed interface ExportUiState {
    data object Idle : ExportUiState
    data object Exporting : ExportUiState
    data class Done(val filePath: String, val byteCount: Long, val requestCount: Int) : ExportUiState
    data class Failed(val message: String) : ExportUiState
}

/**
 * 课程进度抓取的界面状态。
 *
 * Progressing 里带「正在抓第几门课」，因为这个流程要真的把网页一页页翻过去，
 * 十几门课要等几十秒，没有进度提示用户会以为卡死。
 */
sealed interface ProgressUiState {
    data object Idle : ProgressUiState
    data class Progressing(val done: Int, val total: Int, val courseName: String) : ProgressUiState
    data class Success(val courseCount: Int, val workCount: Int, val examCount: Int, val warning: String?) : ProgressUiState
    data class Failure(val message: String) : ProgressUiState
}

/**
 * 检查更新的界面状态。
 *
 * Checking   —— 正在请求 GitHub 的最新 Release
 * Available  —— 有新版本，还没下载
 * Downloading—— 正在下载 APK，带已下载字节数
 * Ready      —— APK 已下载完成，等用户点「安装」
 * UpToDate   —— 已经是最新版本（没有 Release 也走这里，不报错）
 * Failed     —— 请求或下载失败
 */
sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data class Available(val info: com.example.smartlife.updater.UpdateInfo) : UpdateUiState
    data class Downloading(val downloaded: Long, val total: Long) : UpdateUiState
    data class Ready(val info: com.example.smartlife.updater.UpdateInfo, val apkPath: String) : UpdateUiState
    data class UpToDate(val current: String) : UpdateUiState
    data class Failed(val message: String) : UpdateUiState
}

/**
 * 界面层的唯一 ViewModel：把仓库 / 登录态 / 提醒调度三件事收在一处，
 * 各个 Composable 只读状态、只发事件，不直接碰 ServiceLocator。
 */
class AppViewModel(app: Application) : AndroidViewModel(app) {

    private val repository = ServiceLocator.repository
    private val sessionStore = ServiceLocator.sessionStore
    private val reminderScheduler = ServiceLocator.reminderScheduler

    val data: StateFlow<AppData> = repository.data

    val userName: StateFlow<String> = sessionStore.userName
    val cookie: StateFlow<String> = sessionStore.cookie

    private val _isLoggedIn = MutableStateFlow(sessionStore.isLoggedIn)
    val isLoggedIn: StateFlow<Boolean> = _isLoggedIn.asStateFlow()

    private val _syncState = MutableStateFlow<SyncUiState>(SyncUiState.Idle)
    val syncState: StateFlow<SyncUiState> = _syncState.asStateFlow()

    private val _exportState = MutableStateFlow<ExportUiState>(ExportUiState.Idle)
    val exportState: StateFlow<ExportUiState> = _exportState.asStateFlow()

    private val _progressState = MutableStateFlow<ProgressUiState>(ProgressUiState.Idle)
    val progressState: StateFlow<ProgressUiState> = _progressState.asStateFlow()

    private val _updateState = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val updateState: StateFlow<UpdateUiState> = _updateState.asStateFlow()

    /** 是否已经尝试过「进 App 自动同步一次」，避免每次重组都触发。 */
    private var autoSyncAttempted = false

    /** 是否已经在本次进程里静默检查过更新。 */
    private var autoUpdateChecked = false

    /** 登录回跳后重新读取登录态。 */
    fun refreshLoginState() {
        _isLoggedIn.value = sessionStore.isLoggedIn
    }

    /** 登录 Activity 结果回调。RESULT_OK 表示 Cookie 已写入 SessionStore。 */
    fun onLoginResult(resultCode: Int) {
        refreshLoginState()
        if (resultCode == android.app.Activity.RESULT_OK && sessionStore.isLoggedIn) {
            syncNow()
        } else if (resultCode == android.app.Activity.RESULT_OK) {
            // 极少数情况下 WebView 已登录但 Cookie 不完整，提示用户重试。
            _syncState.value = SyncUiState.Failure("登录没有拿到有效的学习通 Cookie，请再试一次。")
        }
    }

    /** 首次进入时如果已登录且本地没有课表，自动同步一次。 */
    fun autoSyncIfNeeded() {
        if (autoSyncAttempted) return
        autoSyncAttempted = true
        if (_isLoggedIn.value && !repository.current.hasTimetable) {
            syncNow()
        }
    }

    /** 手动同步：抓取 -> 合并入库 -> 重排提醒。 */
    fun syncNow() {
        if (_syncState.value is SyncUiState.Syncing) return
        val cookieValue = sessionStore.currentCookie
        if (!sessionStore.isLoggedIn) {
            _isLoggedIn.value = false
            _syncState.value = SyncUiState.NeedLogin
            return
        }
        _syncState.value = SyncUiState.Syncing
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { TimetableSync.sync(cookieValue) }
                    .getOrElse { error ->
                        SyncResult.Failure(error.message?.takeIf { it.isNotBlank() } ?: "同步时发生未知错误。")
                    }
            }
            when (result) {
                is SyncResult.Success -> {
                    val snapshot = result.snapshot
                    repository.update { current ->
                        AppDataCodec.merge(current, snapshot, System.currentTimeMillis())
                    }
                    rescheduleReminders()
                    val courseCount = snapshot.courses.size
                        .takeIf { it > 0 }
                        ?: snapshot.sessions.map { it.courseId }.distinct().size
                    val base = if (courseCount > 0) "已同步 $courseCount 门课程" else "同步完成，但没抓到课程"
                    val warning = result.warnings.firstOrNull()
                    _syncState.value = SyncUiState.Success(
                        if (warning.isNullOrBlank()) base else "$base（$warning）"
                    )
                }

                is SyncResult.NotLoggedIn -> {
                    // 没有有效 Cookie：只刷新登录态，不要顺手动仓库（无意义的写入会触发一次多余的重组）。
                    _isLoggedIn.value = sessionStore.isLoggedIn
                    _syncState.value = SyncUiState.NeedLogin
                }

                is SyncResult.Failure -> {
                    _syncState.value = SyncUiState.Failure(result.message)
                }

                is SyncResult.RawDump -> {
                    // 同步路径不会产出 RawDump；真出现了也只是提示，不吞掉课表
                    _syncState.value = SyncUiState.Failure("同步返回了意料之外的结果，请重试。")
                }
            }
        }
    }

    /** 界面把同步结果提示关掉后调用，避免同类 snackbar 反复弹。 */
    fun consumeSyncState() {
        _syncState.value = SyncUiState.Idle
    }

    fun logout() {
        sessionStore.clear()
        _isLoggedIn.value = false
        _syncState.value = SyncUiState.Idle
        repository.clearAll()
        runCatching { reminderScheduler.cancelAll() }
    }

    // ---- 导出同步原始数据 ----

    /** 导出的文件放在应用私有外部目录，卸载即清理，不需要存储权限。 */
    fun rawDumpDir(): File {
        val base = getApplication<Application>().getExternalFilesDir(null)
            ?: getApplication<Application>().filesDir
        return File(base, "rawdump")
    }

    /**
     * 把同步时看到的原始响应急存成文件，供用户发给开发者核对字段名。
     * 内容含个人信息，只在用户主动点击时生成，且不自动上传。
     */
    fun exportRawData() {
        if (_exportState.value is ExportUiState.Exporting) return
        val cookieValue = sessionStore.currentCookie
        if (!sessionStore.isLoggedIn) {
            _exportState.value = ExportUiState.Failed("还没登录学习通，先登录再导出。")
            return
        }
        _exportState.value = ExportUiState.Exporting
        viewModelScope.launch {
            val stamp = java.time.LocalDateTime.now()
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
            val target = File(rawDumpDir(), "chaoxing-raw-$stamp.txt")
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    rawDumpDir().mkdirs()
                    TimetableSync.exportRaw(getApplication<Application>(), cookieValue, target)
                }.getOrElse { error ->
                    SyncResult.Failure(error.message?.takeIf { it.isNotBlank() } ?: "导出时发生未知错误。")
                }
            }
            _exportState.value = when (result) {
                is SyncResult.RawDump -> ExportUiState.Done(
                    filePath = result.filePath,
                    byteCount = result.byteCount,
                    requestCount = result.requestCount
                )

                is SyncResult.Failure -> ExportUiState.Failed(result.message)

                is SyncResult.NotLoggedIn -> ExportUiState.Failed("登录状态已失效，请重新登录后再导出。")

                is SyncResult.Success -> ExportUiState.Failed("导出时拿到了意料之外的结果，请重试。")
            }
        }
    }

    fun consumeExportState() {
        _exportState.value = ExportUiState.Idle
    }

    // ---- 课程进度 / 作业 / 考试 ----

    /**
     * 抓取课程进度、作业清单和考试安排。
     *
     * [activityContext] 必须是前台 Activity：这个流程要在真实的 WebView 里点开每门课的
     * 作业页和考试页（地址里的 `enc`/`openc` 由页面 JS 现场算出，直连拿不到），
     * 用 applicationContext 建 WebView 做 JS 交互会静默失败。
     */
    fun syncProgress(activityContext: android.content.Context) {
        if (_progressState.value is ProgressUiState.Progressing) return
        if (!sessionStore.isLoggedIn) {
            _progressState.value = ProgressUiState.Failure("还没登录学习通，先登录再抓课程进度。")
            return
        }
        val cookieValue = sessionStore.currentCookie
        val current = repository.current
        val courseIds = current.progress.map { it.courseId }
        val total = courseIds.size
        _progressState.value = ProgressUiState.Progressing(0, total, "")
        viewModelScope.launch {
            val result = withContext(Dispatchers.Main) {
                val sync = com.example.smartlife.chaoxing.ProgressSync(activityContext)
                runCatching {
                    sync.sync(
                        cookie = cookieValue,
                        courseIds = courseIds,
                        termStart = current.termStart
                    ) { done, all, name ->
                        _progressState.value = ProgressUiState.Progressing(done, all, name)
                    }
                }.getOrElse { error ->
                    com.example.smartlife.chaoxing.ProgressResult.Failure(
                        error.message?.takeIf { it.isNotBlank() } ?: "抓取课程进度时发生未知错误。"
                    )
                }
            }
            when (result) {
                is com.example.smartlife.chaoxing.ProgressResult.Success -> {
                    repository.replaceProgress(result.courses, result.at)
                    // 拿到新的截止时间后必须重排，否则作业提醒还挂在上一次的日期上。
                    rescheduleReminders()
                    val workCount = result.courses.sumOf { it.works.size }
                    val examCount = result.courses.sumOf { it.exams.size }
                    _progressState.value = ProgressUiState.Success(
                        courseCount = result.courses.size,
                        workCount = workCount,
                        examCount = examCount,
                        warning = result.warnings.firstOrNull()
                    )
                }

                is com.example.smartlife.chaoxing.ProgressResult.NotLoggedIn -> {
                    // 只按本地会话的真实状态刷新登录位，不硬写成 false：
                    // 抓取时撞登录墙可能是 CookieManager 里的会话过期，但课表数据仍然可用，
                    // 把整页切成「未登录」会让用户以为课表也丢了。
                    _isLoggedIn.value = sessionStore.isLoggedIn
                    _progressState.value = ProgressUiState.Failure(
                        "学习通登录已失效，请点下面的「登录学习通」重新登录后再抓。"
                    )
                }

                is com.example.smartlife.chaoxing.ProgressResult.Failure -> {
                    _progressState.value = ProgressUiState.Failure(result.message)
                    // 抓取失败不动仓库：整份替换会把上次抓到的作业和截止时间清空。
                }
            }
        }
    }

    fun consumeProgressState() {
        _progressState.value = ProgressUiState.Idle
    }

    /** 把导出的文件分享出去（微信/邮件/文件管理器都行）。 */
    fun shareRawDump(filePath: String) {
        val context = getApplication<Application>()
        runCatching {
            val file = File(filePath)
            if (!file.exists()) {
                _exportState.value = ExportUiState.Failed("文件已经不在了，请重新导出。")
                return
            }
            val uri = androidx.core.content.FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                putExtra(android.content.Intent.EXTRA_SUBJECT, file.name)
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = android.content.Intent.createChooser(intent, "分享同步原始数据")
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(chooser)
        }.onFailure { error ->
            _exportState.value = ExportUiState.Failed("分享失败：${error.message ?: "未知原因"}")
        }
    }

    // ---- 提醒设置 ----

    fun setReminderEnabled(enabled: Boolean) = updateReminder { it.copy(enabled = enabled) }

    fun setDefaultLeadMinutes(minutes: Int) = updateReminder { it.copy(defaultLeadMinutes = minutes) }

    fun setReminderSound(sound: Boolean) = updateReminder { it.copy(sound = sound) }

    fun setReminderVibrate(vibrate: Boolean) = updateReminder { it.copy(vibrate = vibrate) }

    /**
     * 单门课的提前量。传 null 表示「跟随全局默认」，即从 perCourseLeadMinutes 里删掉。
     */
    fun setCourseLeadMinutes(courseId: String, minutes: Int?) = updateReminder { settings ->
        val next = settings.perCourseLeadMinutes.toMutableMap()
        if (minutes == null) next.remove(courseId) else next[courseId] = minutes
        settings.copy(perCourseLeadMinutes = next)
    }

    private fun updateReminder(transform: (ReminderSettings) -> ReminderSettings) {
        repository.update { it.copy(reminder = transform(it.reminder)) }
        rescheduleReminders()
    }

    // ---- 学期与作息 ----

    fun setTermStart(date: LocalDate?) {
        repository.setTermStart(date)
        rescheduleReminders()
    }

    fun setTotalWeeks(weeks: Int) {
        repository.update { it.copy(totalWeeks = weeks.coerceIn(1, 30)) }
        rescheduleReminders()
    }

    /** 学习通上显示的姓名。空串表示「不知道」，界面回退显示账号 id。 */
    fun setAccountName(name: String) {
        val clean = name.trim()
        if (clean.isEmpty() || clean.length > 20) return
        repository.update { if (it.accountName == clean) it else it.copy(accountName = clean) }
    }

    // ---- 作息表（多校区） ----

    /** 改某一套作息里第 index 节（0 基）的时间。调用方负责校验。 */
    fun setGroupSectionTime(groupId: String, index: Int, start: String, end: String) {
        repository.setGroupSectionTime(groupId, index, start, end)
        rescheduleReminders()
    }

    /** 改某一套作息的节数。 */
    fun setSectionCount(groupId: String, count: Int) {
        repository.setGroupSectionCount(groupId, count)
        rescheduleReminders()
    }

    /** 默认那套作息的便捷入口，保留旧签名给已有界面用。 */
    fun setSectionTime(index: Int, start: String, end: String) =
        setGroupSectionTime(SectionTimes.DEFAULT_GROUP_ID, index, start, end)

    /**
     * 一次写入整套作息（批量粘贴用）。
     *
     * 学习通接口返回的作息与学校实际作息经常不一致，用户只能从课表页抄时间，
     * 一节节改要点十几次保存，所以这里允许整表覆盖。
     */
    fun setGroupSections(groupId: String, list: List<SectionTime>) {
        repository.setGroupSections(groupId, list)
        rescheduleReminders()
    }

    fun resetSections() {
        repository.setSections(SectionTimes.DEFAULT)
        rescheduleReminders()
    }

    /**
     * 改外观设置。不需要重排闹钟——配色和背景图跟上课时间无关。
     */
    fun setAppearance(appearance: AppearanceSettings) {
        repository.setAppearance(appearance)
    }

    /** 按课程给它所有时段换作息表。groupId 传 null 表示跟随默认。 */
    fun setSessionGroup(courseId: String, groupId: String?) {
        repository.setSessionSectionGroup(courseId, groupId)
        rescheduleReminders()
    }

    /**
     * 按单条时段换作息表。同一门课在两个校区都有排课时，
     * 只改其中一条必须走这个入口，否则会把另一条也一起改掉。
     */
    fun setSessionGroupByKey(sessionKey: String, groupId: String?) {
        repository.update { data ->
            data.copy(
                sessions = data.sessions.map {
                    if (it.key == sessionKey) it.copy(sectionGroupId = groupId) else it
                }
            )
        }
        rescheduleReminders()
    }

    // ---- 待办 ----

    /**
     * 新建或修改一条待办。
     *
     * 任何改动都要重排提醒：改时间会作废旧闹钟、取消「显示在课表」不该影响闹钟但重排一次代价很小，
     * 而漏排一次就可能导致用户错过自己写的备忘 —— 这个方向的错误代价不对称。
     */
    fun saveTodo(todo: TodoTask) {
        repository.upsertTodo(todo)
        rescheduleReminders()
    }

    fun setTodoDone(id: String, done: Boolean) {
        repository.setTodoDone(id, done)
        // 已完成的待办不再提醒，必须重排把它从系统闹钟里撤掉。
        rescheduleReminders()
    }

    fun deleteTodo(id: String) {
        repository.removeTodo(id)
        rescheduleReminders()
    }

    fun clearDoneTodos() {
        repository.clearDoneTodos()
    }

    // ---- 检查更新 ----

    /** 下载更新 APK 的目录。放应用私有外部目录，卸载即清理，不需要存储权限。 */
    fun updateDir(): File {
        val base = getApplication<Application>().getExternalFilesDir(null)
            ?: getApplication<Application>().filesDir
        return File(base, "updates")
    }

    /**
     * 启动时静默检查一次更新。
     *
     * 只有「确实有更新」才会在界面上留下状态（设置页「关于」卡里出现新版本与下载按钮）；
     * 已是最新或检查失败都保持 Idle，不打扰用户，也不联网重试。
     * 每次进程只查一次，用户手动点过「检查更新」后也不会再自动覆盖他的状态。
     */
    fun autoCheckUpdateIfNeeded() {
        if (autoUpdateChecked) return
        autoUpdateChecked = true
        if (_updateState.value !is UpdateUiState.Idle) return
        val current = currentVersionName()
        viewModelScope.launch {
            val result = runCatching { com.example.smartlife.updater.UpdateChecker.check(current) }
                .getOrNull()
            val newer = result as? com.example.smartlife.updater.UpdateCheck.Newer ?: return@launch
            if (_updateState.value is UpdateUiState.Idle) {
                _updateState.value = UpdateUiState.Available(newer.info)
            }
        }
    }

    /** 请求 GitHub 的 latest release，比较版本号。 */
    fun checkUpdate() {
        if (_updateState.value is UpdateUiState.Checking) return
        val current = currentVersionName()
        _updateState.value = UpdateUiState.Checking
        viewModelScope.launch {
            when (val result = com.example.smartlife.updater.UpdateChecker.check(current)) {
                is com.example.smartlife.updater.UpdateCheck.Newer ->
                    _updateState.value = UpdateUiState.Available(result.info)

                is com.example.smartlife.updater.UpdateCheck.UpToDate ->
                    _updateState.value = UpdateUiState.UpToDate(result.current)

                is com.example.smartlife.updater.UpdateCheck.Failure ->
                    _updateState.value = UpdateUiState.Failed(result.message)
            }
        }
    }

    /** 下载已经发现的更新。 */
    fun downloadUpdate() {
        val available = _updateState.value as? UpdateUiState.Available ?: return
        if (_updateState.value is UpdateUiState.Downloading) return
        val info = available.info
        _updateState.value = UpdateUiState.Downloading(0L, info.sizeBytes)
        viewModelScope.launch {
            runCatching {
                com.example.smartlife.updater.UpdateChecker.download(
                    directory = updateDir(),
                    info = info,
                    onProgress = { downloaded, total ->
                        _updateState.value = UpdateUiState.Downloading(downloaded, total)
                    }
                )
            }.onSuccess { file ->
                _updateState.value = UpdateUiState.Ready(info, file.absolutePath)
            }.onFailure { error ->
                _updateState.value = UpdateUiState.Failed(
                    "下载失败：" + (error.message ?: "未知原因")
                )
            }
        }
    }

    /** 把下载好的 APK 交给系统安装器。 */
    fun installUpdate(apkPath: String) {
        val context = getApplication<Application>()
        val file = File(apkPath)
        if (!file.exists()) {
            _updateState.value = UpdateUiState.Failed("安装包已经不在了，请重新下载。")
            return
        }
        if (!com.example.smartlife.updater.UpdateInstaller.canInstall(context)) {
            com.example.smartlife.updater.UpdateInstaller.openInstallPermission(context)
            _updateState.value = UpdateUiState.Failed("请在打开的页面里允许本应用安装未知应用，回来后点「安装」。")
            return
        }
        val started = com.example.smartlife.updater.UpdateInstaller.install(context, file)
        if (!started) {
            _updateState.value = UpdateUiState.Failed("没能拉起系统安装器，可以到「文件」里找 updates 目录手动安装。")
        }
    }

    /** 用户把提示关掉。 */
    fun consumeUpdateState() {
        _updateState.value = UpdateUiState.Idle
    }

    private fun currentVersionName(): String = runCatching {
        com.example.smartlife.BuildConfig.VERSION_NAME
    }.getOrDefault("0")

    /** 数据变化后统一重排提醒。失败不应影响界面，因此吞掉异常只做日志级处理。 */
    private fun rescheduleReminders() {
        runCatching { reminderScheduler.rescheduleAll(repository.current) }
    }
}
