package com.jeannius.lightnovelreader.tts

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaButtonSkipHandlerTest {
    @Test
    fun nextAndPreviousRequestForwardAndBackwardSkips() {
        val calls = mutableListOf<String>()

        assertTrue(dispatch(KeyEvent.KEYCODE_MEDIA_NEXT, calls))
        assertTrue(dispatch(KeyEvent.KEYCODE_MEDIA_PREVIOUS, calls))

        assertEquals(listOf("forward", "backward"), calls)
    }

    @Test
    fun rewindAndFastForwardKeepTheirExistingDirections() {
        val calls = mutableListOf<String>()

        assertTrue(dispatch(KeyEvent.KEYCODE_MEDIA_REWIND, calls))
        assertTrue(dispatch(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, calls))

        assertEquals(listOf("backward", "forward"), calls)
    }

    @Test
    fun recognizedKeysAreConsumedAndOnlyInitialKeyDownSkips() {
        val calls = mutableListOf<String>()
        val keys = listOf(
            KeyEvent.KEYCODE_MEDIA_REWIND to "backward",
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD to "forward",
            KeyEvent.KEYCODE_MEDIA_PREVIOUS to "backward",
            KeyEvent.KEYCODE_MEDIA_NEXT to "forward",
        )

        keys.forEach { (keyCode, _) ->
            assertTrue(dispatch(keyCode, KeyEvent.ACTION_DOWN, 0, calls))
            assertTrue(dispatch(keyCode, KeyEvent.ACTION_DOWN, 1, calls))
            assertTrue(dispatch(keyCode, KeyEvent.ACTION_UP, 0, calls))
        }

        assertEquals(keys.map { it.second }, calls)
    }

    @Test
    fun mediaSkipForwardAndBackwardKeysRemainUnhandled() {
        val calls = mutableListOf<String>()

        assertFalse(dispatch(272, calls))
        assertFalse(dispatch(273, calls))

        assertTrue(calls.isEmpty())
    }

    private fun dispatch(keyCode: Int, calls: MutableList<String>): Boolean = dispatch(
        keyCode = keyCode,
        action = KeyEvent.ACTION_DOWN,
        repeatCount = 0,
        calls = calls,
    )

    private fun dispatch(
        keyCode: Int,
        action: Int,
        repeatCount: Int,
        calls: MutableList<String>,
    ): Boolean = MediaButtonSkipHandler.dispatch(
        keyCode = keyCode,
        action = action,
        repeatCount = repeatCount,
        skipBackward = Runnable { calls.add("backward") },
        skipForward = Runnable { calls.add("forward") },
    )
}
