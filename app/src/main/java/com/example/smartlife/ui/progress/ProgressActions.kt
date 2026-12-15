package com.example.smartlife.ui.progress

import com.example.smartlife.model.CourseProgress
import com.example.smartlife.model.WorkItem

/**
 * 进度页对外的动作。
 *
 * 全部给了默认空实现：AppRoot 接页面时不必被迫同时实现它们。
 *
 * [onOpenCourse] 传整条 [CourseProgress] 而不是只传 id：进度页里有两类课，
 * 有排课的线下课适合打开本地详情页（时间/地点/周次），纯线上课没有排课、
 * 本地详情页是空的，只能打开学习通的课程页。判定需要课程名等字段，
 * 所以由调用方拿着完整对象决定，界面本身不关心。
 */
data class ProgressActions(
    val onMarkWorkDone: (WorkItem) -> Unit = {},
    val onOpenCourse: (CourseProgress) -> Unit = {}
)
