// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSettingsStateTest {
    @Test fun captionsCanBeToggledOnlyWhenTracksExistAndPlayerIsIdle() {
        assertTrue(canToggleCaptions(1, false))
        assertTrue(canToggleCaptions(3, false))
        assertFalse(canToggleCaptions(0, false))
        assertFalse(canToggleCaptions(1, true))
        assertFalse(canToggleCaptions(0, true))
    }
}
