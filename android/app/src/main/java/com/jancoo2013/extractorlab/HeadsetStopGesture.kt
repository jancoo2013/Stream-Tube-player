// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.view.KeyEvent

/**
 * Interprets headset media controls without changing the default single-press
 * play/pause behavior. Some Bluetooth devices normalize a double press to NEXT;
 * others deliver two PLAY_PAUSE/HEADSETHOOK presses.
 *
 * This does not intercept Android's power/side key.
 */
internal class HeadsetStopGesture(private val doublePressWindowMs: Long = 450L) {
    enum class Decision { DEFAULT, STOP, CONSUME }

    private var lastTapAtMs = -1L
    private var consumeUpKeyCode = KeyEvent.KEYCODE_UNKNOWN

    fun onKey(keyCode: Int, action: Int, repeatCount: Int, nowMs: Long): Decision {
        if (action == KeyEvent.ACTION_UP) {
            if (keyCode == consumeUpKeyCode) {
                consumeUpKeyCode = KeyEvent.KEYCODE_UNKNOWN
                return Decision.CONSUME
            }
            return Decision.DEFAULT
        }
        if (action != KeyEvent.ACTION_DOWN || repeatCount != 0) return Decision.DEFAULT

        if (keyCode == KeyEvent.KEYCODE_MEDIA_NEXT) {
            lastTapAtMs = -1L
            consumeUpKeyCode = keyCode
            return Decision.STOP
        }
        if (keyCode != KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE &&
            keyCode != KeyEvent.KEYCODE_HEADSETHOOK) {
            lastTapAtMs = -1L
            return Decision.DEFAULT
        }

        val isDoubleTap = lastTapAtMs >= 0 &&
            nowMs >= lastTapAtMs && nowMs - lastTapAtMs <= doublePressWindowMs
        lastTapAtMs = if (isDoubleTap) -1L else nowMs
        if (isDoubleTap) {
            consumeUpKeyCode = keyCode
            return Decision.STOP
        }
        return Decision.DEFAULT
    }
}
