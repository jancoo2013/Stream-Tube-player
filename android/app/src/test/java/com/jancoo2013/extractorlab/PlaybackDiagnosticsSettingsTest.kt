// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.content.ClipDescription
import android.content.ClipboardManager
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlaybackDiagnosticsSettingsTest {
    @Test fun copiesClosedSessionToClipboardAndClearPreventsCopyingAgain() {
        val context = RuntimeEnvironment.getApplication()
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        val trace = PlaybackTrace({ 100L }, 2, 12)
        trace.setEnabled(true)
        trace.begin(PlaybackTrace.Event.VIDEO_OPENED).close()

        assertTrue(copyPlaybackReport(context, trace))
        val clip = requireNotNull(clipboard.primaryClip)
        assertTrue(clip.getItemAt(0).text.contains("PLAYER_CLOSED"))
        assertTrue(clip.description.extras!!.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE))

        trace.clear()
        clipboard.clearPrimaryClip()
        assertFalse(copyPlaybackReport(context, trace))
        assertFalse(clipboard.hasPrimaryClip())
    }

    @Test fun identifiesDashInitializationIndexAndMergedRanges() {
        val index = LabProvider.VideoIndex(640, 360, 450_000, "avc1", 10000, 0, 119, 120, 239)
        assertEquals(1, dashRange(index, 0, 120))
        assertEquals(2, dashRange(index, 120, 120))
        assertEquals(3, dashRange(index, 0, 240))
        assertEquals(0, dashRange(index, 240, 120))
        assertEquals(0, dashRange(null, 0, 120))
    }
}
