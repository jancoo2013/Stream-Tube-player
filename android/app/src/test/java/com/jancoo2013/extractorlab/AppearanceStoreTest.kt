// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.content.Context
import com.jancoo2013.videoplayer.DEFAULT_ACCENT_RGB
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class AppearanceStoreTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before fun reset() {
        context.getSharedPreferences("stream_tube_appearance", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test fun draftAppearanceIsNotWrittenUntilSave() {
        val store = AppearanceStore(context)
        val initial = store.current
        val draft = initial.copy(darkTheme = false, accentRgb = 0x123456)
        assertEquals(initial, AppearanceStore(context).current)
        store.save(draft)
        assertEquals(draft, store.current)
        assertEquals(draft, AppearanceStore(context).current)
    }

    @Test fun defaultsPreserveCurrentBrandAndDarkTheme() {
        val store = AppearanceStore(context)
        assertTrue(store.current.darkTheme)
        assertEquals(DEFAULT_ACCENT_RGB, store.current.accentRgb)
    }

    @Test fun appearanceSurvivesNewStoreInstance() {
        val store = AppearanceStore(context)
        store.setDarkTheme(false)
        store.setAccent(0xA13CEE)
        val reopened = AppearanceStore(context)
        assertFalse(reopened.current.darkTheme)
        assertEquals(0xA13CEE, reopened.current.accentRgb)
    }

    @Test fun userCanSelectBlackWhiteOrFullRgbExtremes() {
        val store = AppearanceStore(context)
        store.setAccent(0x000000)
        assertEquals(0, store.current.accentRgb)
        store.setAccent(0xFFFFFF)
        assertEquals(0xFFFFFF, store.current.accentRgb)
        store.setAccent(DEFAULT_ACCENT_RGB)
        assertEquals(DEFAULT_ACCENT_RGB, store.current.accentRgb)
    }

    @Test fun invalidColorIsNotPersisted() {
        val store = AppearanceStore(context)
        store.setAccent(-1)
        store.setAccent(0x1000000)
        assertEquals(DEFAULT_ACCENT_RGB, AppearanceStore(context).current.accentRgb)
    }

    @Test fun corruptedStoredColorFallsBackWithoutResettingTheme() {
        context.getSharedPreferences("stream_tube_appearance", Context.MODE_PRIVATE)
            .edit().putInt("accent_rgb", -42).putBoolean("dark_theme", false).commit()
        val store = AppearanceStore(context)
        assertEquals(DEFAULT_ACCENT_RGB, store.current.accentRgb)
        assertFalse(store.current.darkTheme)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class AccentColorMathTest {
    @Test fun edgesCoverRgbEndpoints() {
        assertEquals(0xFF0000, AccentColorMath.fromMap(0f, 0f, 1f))
        assertEquals(0xFFFFFF, AccentColorMath.fromMap(0f, 1f, 1f))
        assertEquals(0x000000, AccentColorMath.fromMap(0.5f, 0f, 0f))
    }

    @Test fun outOfBoundsTouchesAreClamped() {
        assertEquals(
            AccentColorMath.fromMap(0f, 1f, 1f),
            AccentColorMath.fromMap(-3f, 5f, 9f)
        )
    }

    @Test fun brandAccentCanBeRecoveredFromTwoDimensionalPicker() {
        val hsv = AccentColorMath.hsv(DEFAULT_ACCENT_RGB)
        val restored = AccentColorMath.fromMap(
            hsv[0] / 359.999f, 1f - hsv[1], hsv[2]
        )
        val a = DEFAULT_ACCENT_RGB
        for (shift in listOf(0, 8, 16)) {
            assertTrue(kotlin.math.abs(((a shr shift) and 255) - ((restored shr shift) and 255)) <= 1)
        }
    }
}
