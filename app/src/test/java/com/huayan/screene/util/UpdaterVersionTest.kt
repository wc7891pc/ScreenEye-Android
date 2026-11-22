package com.huayan.screene.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 版本号比较与更新判定的纯逻辑测试（不触碰网络与 Android 运行时） */
class UpdaterVersionTest {

    @Test
    fun newerPatchVersionIsDetected() {
        assertTrue(Updater.isNewer("1.4", "1.3"))
        assertTrue(Updater.isNewer("v1.4", "1.3"))
        assertTrue(Updater.isNewer("1.4.0", "1.3.9"))
    }

    @Test
    fun sameVersionIsNotAnUpdate() {
        assertFalse(Updater.isNewer("1.4", "1.4"))
        assertFalse(Updater.isNewer("v1.4", "1.4"))
        assertFalse(Updater.isNewer("1.4.0", "1.4"))
    }

    @Test
    fun olderVersionIsNotAnUpdate() {
        assertFalse(Updater.isNewer("1.3", "1.4"))
        assertFalse(Updater.isNewer("1.3.9", "1.4.0"))
    }

    @Test
    fun multiSegmentComparison() {
        assertTrue(Updater.isNewer("1.4.2", "1.4"))
        assertFalse(Updater.isNewer("1.4", "1.4.1"))
        assertTrue(Updater.isNewer("2.0", "1.99"))
    }
}
