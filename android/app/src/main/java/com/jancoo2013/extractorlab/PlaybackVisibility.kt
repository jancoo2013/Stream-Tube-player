// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

internal enum class OutputMode { VIDEO, DISABLE_VIDEO, PAUSE }

internal object PlaybackVisibility {
    fun mode(visible: Boolean, interactive: Boolean, settings: Preferences): OutputMode {
        if (visible && interactive) return OutputMode.VIDEO
        if (!settings.background) return OutputMode.PAUSE
        if (!settings.audioOnly) return OutputMode.VIDEO
        return OutputMode.DISABLE_VIDEO
    }
}
