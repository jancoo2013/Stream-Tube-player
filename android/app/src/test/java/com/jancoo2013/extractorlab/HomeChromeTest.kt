// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class HomeChromeTest {
    @Test
    fun everyLibraryCollectionSelectsLibraryInTheBottomBar() {
        assertEquals(Destination.HOME, Destination.HOME.bottomTab)
        assertEquals(Destination.LIBRARY, Destination.LIBRARY.bottomTab)
        assertEquals(Destination.SETTINGS, Destination.SETTINGS.bottomTab)
        Destination.libraryEntries.forEach { collection ->
            assertEquals(collection.name, Destination.LIBRARY, collection.bottomTab)
        }
    }

    @Test
    fun homeRefreshShowsOnlyFailures() {
        assertNull(homeRefreshError(requests = 0, failures = 0))
        assertNull(homeRefreshError(requests = 3, failures = 0))
        assertEquals("Не удалось получить новые видео. Показаны сохранённые рекомендации.",
            homeRefreshError(requests = 2, failures = 2))
        assertEquals("Часть источников недоступна. Можно повторить обновление.",
            homeRefreshError(requests = 2, failures = 1))
    }

    @Test
    fun homeFocusColorRemainsReadableForExtremeAccentsInBothThemes() {
        val dark = darkColorScheme(
            onSurface = Color(0xFFF1F4F5),
            surfaceContainerLow = Color(0xFF1C242B)
        )
        val light = lightColorScheme(
            onSurface = Color(0xFF101418),
            surfaceContainerLow = Color(0xFFF2F5F7)
        )
        for (theme in listOf(dark, light)) {
            for (accent in listOf(Color.Black, Color.White, Color.Red, Color.Green, Color.Blue)) {
                val background = theme.surfaceContainerLow.luminance()
                val foreground = homeAccent(theme.copy(primary = accent)).luminance()
                val contrast = (maxOf(foreground, background) + .05f) / (minOf(foreground, background) + .05f)
                assertTrue("Accent $accent has contrast $contrast", contrast >= 4.5f)
            }
        }
    }
}
