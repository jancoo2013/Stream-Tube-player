package com.jancoo2013.extractorlab

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackVisibilityTest {
    @Test fun lockPipFallbackAndBackgroundPreference() {
        val p = Preferences()
        assertEquals(OutputMode.VIDEO, PlaybackVisibility.mode(true, true, p))
        assertEquals(OutputMode.DISABLE_VIDEO, PlaybackVisibility.mode(true, false, p))
        assertEquals(OutputMode.DISABLE_VIDEO, PlaybackVisibility.mode(false, true, p))
        assertEquals(OutputMode.DISABLE_VIDEO, PlaybackVisibility.mode(false, false, p))
        assertEquals(OutputMode.VIDEO, PlaybackVisibility.mode(true, true, p))
        assertEquals(OutputMode.VIDEO, PlaybackVisibility.mode(false, false, p.copy(audioOnly = false)))
        assertEquals(OutputMode.PAUSE, PlaybackVisibility.mode(false, false, p.copy(background = false)))
    }
}
