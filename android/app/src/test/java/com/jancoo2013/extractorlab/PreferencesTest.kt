package com.jancoo2013.extractorlab

import org.junit.Assert.*
import org.junit.Test

class PreferencesTest {
    @Test fun allSupportedSpeedsRoundTripAndInvalidPreferencesFallBack() {
        for (speed in Preferences.speeds)
            assertEquals(speed, Preferences.parse(mapOf("speed" to speed.toString())).speed, 0f)
        val invalid = Preferences.parse(mapOf("speed" to "NaN", "quality" to "-1", "background" to "broken"))
        assertEquals(Preferences(), invalid)
        assertEquals(0, QualityOrder.defaultIndex(listOf("720p","1080p"), 720))
    }
}
