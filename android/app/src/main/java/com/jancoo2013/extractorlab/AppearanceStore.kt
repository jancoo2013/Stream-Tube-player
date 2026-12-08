// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.jancoo2013.videoplayer.DEFAULT_ACCENT_RGB

/** Appearance preferences are independent of the personalized recommendation profile. */
internal data class AppearanceConfig(
    val darkTheme: Boolean = true,
    val accentRgb: Int = DEFAULT_ACCENT_RGB
)

internal object AppearanceRules {
    fun validRgb(rgb: Int): Boolean = rgb in 0..0xFFFFFF
    fun normalizeRgb(rgb: Int): Int = rgb.takeIf(::validRgb) ?: DEFAULT_ACCENT_RGB
}

internal class AppearanceStore(context: Context) {
    private val storage = context.applicationContext.getSharedPreferences(
        "stream_tube_appearance", Context.MODE_PRIVATE
    )

    var current by mutableStateOf(
        AppearanceConfig(
            darkTheme = runCatching { storage.getBoolean("dark_theme", true) }.getOrDefault(true),
            accentRgb = AppearanceRules.normalizeRgb(
                runCatching { storage.getInt("accent_rgb", DEFAULT_ACCENT_RGB) }
                    .getOrDefault(DEFAULT_ACCENT_RGB)
            )
        )
    )
        private set

    fun save(config: AppearanceConfig) {
        require(AppearanceRules.validRgb(config.accentRgb))
        if (current == config) return
        storage.edit().putBoolean("dark_theme", config.darkTheme).putInt("accent_rgb", config.accentRgb).apply()
        current = config
    }

    fun setDarkTheme(enabled: Boolean) {
        if (current.darkTheme == enabled) return
        storage.edit().putBoolean("dark_theme", enabled).apply()
        current = current.copy(darkTheme = enabled)
    }

    fun setAccent(rgb: Int) {
        if (!AppearanceRules.validRgb(rgb) || current.accentRgb == rgb) return
        storage.edit().putInt("accent_rgb", rgb).apply()
        current = current.copy(accentRgb = rgb)
    }
}
