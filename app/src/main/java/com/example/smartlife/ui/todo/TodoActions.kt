package com.example.smartlife.ui.todo

import com.example.smartlife.model.TodoTask

/**
 * 待办页需要的数据操作。
 *
 * 和其它页面一样用「一包回调」而不是直接持有 ViewModel：
 * 界面层只负责长什么样，落盘、重排提醒都在上层完成。
 * 默认值全是空操作，这样调用方偶尔漏接一个也不会崩。
 */
data class TodoActions(
    val onSave: (TodoTask) -> Unit = {},
    val onToggleDone: (id: String, done: Boolean) -> Unit = { _, _ -> },
    val onDelete: (id: String) -> Unit = {},
    val onClearDone: () -> Unit = {}
)
