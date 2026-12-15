package com.example.smartlife.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 版本号比较的单元测试。
 *
 * 这段逻辑容易在「1.0 vs 1.0.0」「v1.2.0 vs 1.1.9」这类边界上出错，
 * 而且一旦判错，用户要么永远收不到更新，要么每次打开都被提示有新版本。
 */
class UpdateCheckerTest {

    @Test
    fun vPrefixIsIgnored() {
        assertEquals(listOf(1, 2, 3), UpdateChecker.versionParts("v1.2.3"))
        assertEquals(listOf(10, 0), UpdateChecker.versionParts("V10.0"))
    }

    @Test
    fun suffixAfterDashIsIgnored() {
        assertEquals(listOf(1, 2, 3), UpdateChecker.versionParts("1.2.3-beta.1"))
    }

    @Test
    fun garbageBecomesZero() {
        assertEquals(listOf(0), UpdateChecker.versionParts(""))
        assertEquals(listOf(0), UpdateChecker.versionParts("abc"))
    }

    @Test
    fun majorBumpIsNewer() {
        assertTrue(UpdateChecker.isNewer("2.0", "1.9.9"))
        assertFalse(UpdateChecker.isNewer("1.9.9", "2.0"))
    }

    @Test
    fun sameVersionIsNotNewer() {
        assertFalse(UpdateChecker.isNewer("1.0", "1.0"))
        assertFalse(UpdateChecker.isNewer("v1.0", "1.0"))
        assertFalse(UpdateChecker.isNewer("1.0.0", "1.0"))
    }

    @Test
    fun minorBumpIsNewer() {
        assertTrue(UpdateChecker.isNewer("1.0.1", "1.0"))
        assertFalse(UpdateChecker.isNewer("1.0", "1.0.1"))
    }

    @Test
    fun longerVersionWithTrailingZeroIsNotNewer() {
        assertFalse(UpdateChecker.isNewer("1.2.0", "1.2"))
        assertFalse(UpdateChecker.isNewer("1.2", "1.2.0"))
    }

    @Test
    fun twoDigitSegmentsCompareNumerically() {
        assertTrue(UpdateChecker.isNewer("1.10", "1.9"))
        assertFalse(UpdateChecker.isNewer("1.9", "1.10"))
    }

    @Test
    fun patchBumpFromZero() {
        assertTrue(UpdateChecker.isNewer("v1.0.1", "1.0"))
    }
}
