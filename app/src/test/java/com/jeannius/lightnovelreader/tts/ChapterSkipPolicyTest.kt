package com.jeannius.lightnovelreader.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChapterSkipPolicyTest {
    @Test
    fun movesForwardAndBackwardByThirtySeconds() {
        assertEquals(45_000L, target(15_000L, 120_000L, skipForward = true))
        assertEquals(45_000L, target(75_000L, 120_000L, skipForward = false))
    }

    @Test
    fun clampsAtChapterStartAndEnd() {
        assertEquals(0L, target(10_000L, 120_000L, skipForward = false))
        assertEquals(120_000L, target(110_000L, 120_000L, skipForward = true))
    }

    @Test
    fun exactThirtySecondBoundariesClampToChapterEdges() {
        assertEquals(0L, target(30_000L, 120_000L, skipForward = false))
        assertEquals(120_000L, target(90_000L, 120_000L, skipForward = true))
    }

    @Test
    fun shortChapterForwardSkipClampsToItsEnd() {
        assertEquals(20_000L, target(0L, 20_000L, skipForward = true))
    }

    @Test
    fun invalidDurationAndMissingMediaHaveNoTarget() {
        assertNull(target(0L, 0L, skipForward = true))
        assertNull(target(0L, -1L, skipForward = false))
        assertNull(target(0L, 120_000L, skipForward = true, hasMedia = false))
    }

    @Test
    fun extremePositionsAreClampedWithoutOverflow() {
        assertEquals(30_000L, target(Long.MIN_VALUE, Long.MAX_VALUE, skipForward = true))
        assertEquals(Long.MAX_VALUE, target(Long.MAX_VALUE, Long.MAX_VALUE, skipForward = true))
        assertEquals(Long.MAX_VALUE - 30_000L,
            target(Long.MAX_VALUE, Long.MAX_VALUE, skipForward = false))
    }

    private fun target(
        currentPositionMs: Long,
        durationMs: Long,
        skipForward: Boolean,
        hasMedia: Boolean = true,
    ): Long? = ChapterSkipPolicy.calculateTargetPosition(
        currentPositionMs = currentPositionMs,
        durationMs = durationMs,
        skipForward = skipForward,
        hasMedia = hasMedia,
    )
}
