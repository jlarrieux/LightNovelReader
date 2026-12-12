package com.jeannius.lightnovelreader.tts

import android.view.KeyEvent

/** Dispatches supported media key events to the service's fixed skip actions. */
object MediaButtonSkipHandler {
    @JvmStatic
    fun dispatch(
        keyCode: Int,
        action: Int,
        repeatCount: Int,
        skipBackward: Runnable,
        skipForward: Runnable,
    ): Boolean {
        val skipAction = when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_REWIND,
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> skipBackward
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
            KeyEvent.KEYCODE_MEDIA_NEXT -> skipForward
            else -> return false
        }

        if (action == KeyEvent.ACTION_DOWN && repeatCount == 0) {
            skipAction.run()
        }
        return true
    }
}
