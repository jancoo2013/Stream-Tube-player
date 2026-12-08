// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Test

class HeadsetStopGestureTest {
    private val playPause = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
    private val down = KeyEvent.ACTION_DOWN
    private val up = KeyEvent.ACTION_UP

    @Test fun singlePressPreservesNativePlayPause() {
        val gesture = HeadsetStopGesture()
        assertEquals(HeadsetStopGesture.Decision.DEFAULT, gesture.onKey(playPause, down, 0, 1000))
        assertEquals(HeadsetStopGesture.Decision.DEFAULT, gesture.onKey(playPause, up, 0, 1020))
        assertEquals(HeadsetStopGesture.Decision.DEFAULT, gesture.onKey(playPause, down, 0, 1600))
    }

    @Test fun doublePressStopsAndConsumesTrailingRelease() {
        val gesture = HeadsetStopGesture()
        assertEquals(HeadsetStopGesture.Decision.DEFAULT, gesture.onKey(playPause, down, 0, 1000))
        gesture.onKey(playPause, up, 0, 1020)
        assertEquals(HeadsetStopGesture.Decision.STOP, gesture.onKey(playPause, down, 0, 1300))
        assertEquals(HeadsetStopGesture.Decision.CONSUME, gesture.onKey(playPause, up, 0, 1330))
        assertEquals(HeadsetStopGesture.Decision.DEFAULT, gesture.onKey(playPause, down, 0, 1500))
    }

    @Test fun bluetoothNextEventStopsWhenOsNormalizesDoubleTap() {
        val gesture = HeadsetStopGesture()
        assertEquals(HeadsetStopGesture.Decision.STOP,
            gesture.onKey(KeyEvent.KEYCODE_MEDIA_NEXT, down, 0, 1000))
        assertEquals(HeadsetStopGesture.Decision.CONSUME,
            gesture.onKey(KeyEvent.KEYCODE_MEDIA_NEXT, up, 0, 1050))
    }

    @Test fun headsetHookIsAlsoSupported() {
        val gesture = HeadsetStopGesture()
        assertEquals(HeadsetStopGesture.Decision.DEFAULT,
            gesture.onKey(KeyEvent.KEYCODE_HEADSETHOOK, down, 0, 1000))
        assertEquals(HeadsetStopGesture.Decision.STOP, gesture.onKey(playPause, down, 0, 1250))
    }

    @Test fun repeatsLongPressPowerAndOtherKeysDoNotStop() {
        val gesture = HeadsetStopGesture()
        assertEquals(HeadsetStopGesture.Decision.DEFAULT, gesture.onKey(playPause, down, 0, 1000))
        assertEquals(HeadsetStopGesture.Decision.DEFAULT, gesture.onKey(playPause, down, 1, 1100))
        assertEquals(HeadsetStopGesture.Decision.DEFAULT, gesture.onKey(KeyEvent.KEYCODE_POWER, down, 0, 1200))
        assertEquals(HeadsetStopGesture.Decision.DEFAULT, gesture.onKey(playPause, down, 0, 1350))
        assertEquals(HeadsetStopGesture.Decision.DEFAULT, gesture.onKey(playPause, down, 0, 1900))
        assertEquals(HeadsetStopGesture.Decision.DEFAULT, gesture.onKey(playPause, up, 0, 1910))
    }
}
