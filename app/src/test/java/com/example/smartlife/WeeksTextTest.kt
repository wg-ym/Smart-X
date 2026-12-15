package com.example.smartlife

import com.example.smartlife.ui.components.weekRangeText
import com.example.smartlife.ui.components.weeksText
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 周次文案。
 *
 * 起因是用户真机截图：体育Ⅰ 的周次是「第 5、6、7、8、9、10、12、14、16、17 周」
 * 这一长串，详情页里把同一行左侧的内容挤成了竖排一列。
 * 光给 Text 加宽度约束只是治标，真正要做的是别把二十多个字全列出来。
 */
class WeeksTextTest {

    @Test
    fun everyWeekWhenEmpty() {
        assertEquals("每周", weeksText(emptyList()))
        assertEquals("每周都上", weekRangeText(listOf(emptyList())))
    }

    @Test
    fun contiguousRangeCollapses() {
        assertEquals("第 1-16 周", weeksText((1..16).toList()))
        assertEquals("第 5-17 周", weeksText((5..17).toList()))
    }

    @Test
    fun singleWeekHasNoDash() {
        assertEquals("第 14 周", weeksText(listOf(14)))
    }

    @Test
    fun disjointWeeksCollapsePerRun() {
        // 用户真实数据里最常见的样子：中间跳几周。
        val weeks = listOf(5, 6, 7, 8, 9, 10, 12, 14, 16, 17)
        assertEquals("第 5-10、12、14、16-17 周", weeksText(weeks))
    }

    @Test
    fun threeConsecutiveFirstThenSingles() {
        // 用户截图里思想道德与法治就是这种「前三周连上、后面开天窗」的形状。
        val weeks = listOf(5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 16)
        assertEquals("第 5-14、16 周", weeksText(weeks))
    }

    @Test
    fun duplicatesAndOrderDoNotMatter() {
        assertEquals("第 3-5 周", weeksText(listOf(5, 3, 4, 3, 5)))
    }

    @Test
    fun weekRangeMergesAllSessions() {
        val sets = listOf(listOf(1, 2, 3), listOf(8, 9, 10))
        assertEquals("第 1-3、8-10 周", weekRangeText(sets))
    }

    @Test
    fun weekRangeSaysEveryWeekWhenAnySessionIsEveryWeek() {
        // 一门课两段排课，一段每周都上、一段只在 5-17 周：
        // 整体就是「每周都上」，不能报成 5-17。
        val sets = listOf(emptyList(), listOf(5, 6, 7))
        assertEquals("每周都上", weekRangeText(sets))
    }

    @Test
    fun weekRangeHandlesMissingWeeks() {
        assertEquals("每周都上", weekRangeText(emptyList()))
        assertEquals("每周都上", weekRangeText(listOf(emptyList(), emptyList())))
    }
}
