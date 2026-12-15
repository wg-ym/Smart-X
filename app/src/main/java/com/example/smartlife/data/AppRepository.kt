package com.example.smartlife.data

import android.content.Context
import android.content.SharedPreferences
import com.example.smartlife.model.AppData
import com.example.smartlife.model.AppearanceSettings
import com.example.smartlife.model.CourseProgress
import com.example.smartlife.model.SectionGroup
import com.example.smartlife.model.SectionTime
import com.example.smartlife.model.SectionTimes
import com.example.smartlife.model.TodoTask
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 本地数据仓库。数据量小（几十门课），直接整份 JSON 存 SharedPreferences，
 * 保证同步写入、进程重启后可恢复，不引入数据库依赖。
 */
class AppRepository private constructor(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    private val _data = MutableStateFlow(AppDataCodec.decode(prefs.getString(KEY_DATA, null)))
    val data: StateFlow<AppData> = _data.asStateFlow()

    val current: AppData get() = _data.value

    @Synchronized
    fun update(transform: (AppData) -> AppData) {
        val next = transform(_data.value)
        _data.value = next
        prefs.edit().putString(KEY_DATA, AppDataCodec.encode(next)).apply()
    }

    fun replace(data: AppData) = update { data }

    fun setTermStart(date: java.time.LocalDate?) = update { it.copy(termStart = date) }

    fun setSections(list: List<SectionTime>) = update { it.copy(sections = SectionTimes.normalize(list)) }

    /**
     * 改某一套作息表的时间，按 index。默认那组写 [AppData.sections]，其它组写进 sectionGroups。
     * index 越界直接忽略——比起抛异常让整个设置页崩掉，静默无操作更合理。
     */
    fun setGroupSectionTime(groupId: String, index: Int, start: String, end: String) = update { data ->
        val next = SectionTime(start.trim(), end.trim())
        if (groupId == SectionTimes.DEFAULT_GROUP_ID) {
            val list = SectionTimes.normalize(data.sections).toMutableList()
            if (index !in list.indices) return@update data
            list[index] = next
            data.copy(sections = list)
        } else {
            val groups = data.sectionGroups.toMutableList()
            val pos = groups.indexOfFirst { it.id == groupId }
            if (pos < 0) return@update data
            val list = SectionTimes.normalize(groups[pos].sections).toMutableList()
            if (index !in list.indices) return@update data
            list[index] = next
            groups[pos] = groups[pos].copy(sections = list)
            data.copy(sectionGroups = groups)
        }
    }

    /** 给某一套作息表增删节次（截断到 [count] 节，多出来的补默认间隔）。 */
    fun setGroupSectionCount(groupId: String, count: Int) = update { data ->
        val safeCount = count.coerceIn(SectionTimes.MIN_SECTIONS, SectionTimes.MAX_SECTIONS)
        val resize: (List<SectionTime>) -> List<SectionTime> = { current ->
            val list = SectionTimes.normalize(current)
            when {
                safeCount == list.size -> list
                safeCount < list.size -> list.take(safeCount)
                else -> list + SectionTimes.generateTail(list, safeCount)
            }
        }
        if (groupId == SectionTimes.DEFAULT_GROUP_ID) {
            data.copy(sections = resize(data.sections))
        } else {
            val groups = data.sectionGroups.toMutableList()
            val pos = groups.indexOfFirst { it.id == groupId }
            if (pos < 0) return@update data
            groups[pos] = groups[pos].copy(sections = resize(groups[pos].sections))
            data.copy(sectionGroups = groups)
        }
    }

    fun setSectionGroups(groups: List<SectionGroup>) =
        update { it.copy(sectionGroups = groups.distinctBy { g -> g.id }) }

    /**
     * 整表覆盖某一套作息。
     *
     * 存在的理由：用户学校的真实作息往往与学习通后台配的那套不一致，
     * 而真实作息又只能在课表页上肉眼看到（接口不返回）。
     * 一节一节点「保存」改 12 次太慢，所以给一个批量粘贴入口，一次写完整表。
     * 这里只做归一化（空表回退默认、超长截断），不校验先后顺序——
     * 顺序对不对是用户在预览里自己确认的事，不该在写库时静默改动。
     */
    fun setGroupSections(groupId: String, list: List<SectionTime>) = update { data ->
        val normalized = SectionTimes.normalize(list)
        if (groupId == SectionTimes.DEFAULT_GROUP_ID) {
            data.copy(sections = normalized)
        } else {
            val groups = data.sectionGroups.toMutableList()
            val pos = groups.indexOfFirst { it.id == groupId }
            if (pos < 0) return@update data
            groups[pos] = groups[pos].copy(sections = normalized)
            data.copy(sectionGroups = groups)
        }
    }

    fun setReminder(settings: com.example.smartlife.model.ReminderSettings) =
        update { it.copy(reminder = settings) }

    /** 改外观设置（主题色 / 液态玻璃 / 背景图）。 */
    fun setAppearance(appearance: AppearanceSettings) = update { it.copy(appearance = appearance) }

    // ---------------------------------------------------------------- 待办

    /**
     * 新增或替换一条待办（按 id 匹配）。
     *
     * 排序交给界面自己按需要排（[AppData.openTodos] / [AppData.todosOn]），
     * 仓库只保证同一 id 不会重复存两份。
     */
    fun upsertTodo(todo: TodoTask) = update { data ->
        val exists = data.todos.any { it.id == todo.id }
        val next = if (exists) {
            data.todos.map { if (it.id == todo.id) todo else it }
        } else {
            data.todos + todo
        }
        data.copy(todos = next)
    }

    /** 勾选/取消勾选完成状态。完成时记下时间点，取消时清掉。 */
    fun setTodoDone(id: String, done: Boolean, now: Long = System.currentTimeMillis()) = update { data ->
        data.copy(
            todos = data.todos.map {
                if (it.id != id) it else it.copy(done = done, doneAt = if (done) now else null)
            }
        )
    }

    fun removeTodo(id: String) = update { data -> data.copy(todos = data.todos.filterNot { it.id == id }) }

    /** 清掉所有已完成的待办，界面上「清理已完成」用。 */
    fun clearDoneTodos() = update { data -> data.copy(todos = data.todos.filterNot { it.done }) }

    // ---------------------------------------------------------------- 课程进度 / 作业 / 考试

    /**
     * 整份替换课程进度。
     *
     * 用整份替换而不是合并：学习通那边作业可能被老师改期、撤销或新增，
     * 保留旧条目会让「已截止」的幽灵项一直挂在界面上提醒用户。
     * 抓取失败时调用方不该调这个，否则会把上一次的好数据清空。
     */
    fun replaceProgress(progress: List<CourseProgress>, syncedAt: Long = System.currentTimeMillis()) =
        update { data ->
            data.copy(
                progress = progress.distinctBy { it.courseId },
                progressSyncedAt = if (progress.isEmpty()) data.progressSyncedAt else syncedAt
            )
        }

    /** 给某门课换作息表。groupId 传 null 表示跟随默认。 */
    fun setSessionSectionGroup(courseId: String, groupId: String?) = update { data ->
        data.copy(
            sessions = data.sessions.map {
                if (it.courseId == courseId) it.copy(sectionGroupId = groupId) else it
            }
        )
    }

    fun clearAll() {
        update { AppData() }
        prefs.edit().remove(KEY_DATA).apply()
    }

    companion object {
        private const val PREF_NAME = "smart_life_data"
        private const val KEY_DATA = "app_data_json"

        @Volatile
        private var instance: AppRepository? = null

        fun get(context: Context): AppRepository =
            instance ?: synchronized(this) {
                instance ?: AppRepository(context).also { instance = it }
            }
    }
}
