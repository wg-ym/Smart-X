package com.example.smartlife.model

import java.time.LocalDate

/**
 * 一次从学习通抓取回来的课表快照。
 * 由 chaoxing 包产出，交给 AppRepository 合并进本地数据。
 */
data class TimetableSnapshot(
    val courses: List<Course> = emptyList(),
    val sessions: List<CourseSession> = emptyList(),
    /** 学校作息表；抓不到就是 null，由调用方保留用户现有设置 */
    val sections: List<SectionTime>? = null,
    /** 多校区作息：除默认之外每套一组；抓不到就是 null */
    val sectionGroups: List<SectionGroup>? = null,
    /** 学期第一周的周一 */
    val termStart: LocalDate? = null,
    val totalWeeks: Int? = null,
    /** 学习通上显示的姓名；抓不到就是 null，不覆盖用户本地已有的名字 */
    val accountName: String? = null,
    /** 数据来源描述，例如 "学习通 /pc/curriculum/getMyLessons" */
    val source: String = ""
)

sealed interface SyncResult {
    data class Success(val snapshot: TimetableSnapshot, val warnings: List<String> = emptyList()) : SyncResult

    /** 没有登录 Cookie 或 Cookie 已失效 */
    data object NotLoggedIn : SyncResult

    data class Failure(val message: String) : SyncResult

    /**
     * 「导出原始响应」的结果，供用户把真实数据发给开发者定位字段名。
     * 内容里含 Cookie 与个人信息，只在用户主动触发时才生成，且不自动上传。
     */
    data class RawDump(val filePath: String, val byteCount: Long, val requestCount: Int) : SyncResult
}
