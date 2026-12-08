// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

internal fun copyPlaybackReport(context: Context, trace: PlaybackTrace = PlaybackTrace.LOCAL): Boolean =
    trace.copyTo { report ->
        val clip = ClipData.newPlainText("Диагностика воспроизведения", report)
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    }

@Composable
internal fun PlaybackDiagnosticsSettings() {
    val trace = PlaybackTrace.LOCAL
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(trace.enabled()) }
    var status by remember { mutableStateOf("") }
    StudioSection("Диагностика воспроизведения") {
        Option("Записывать диагностику", enabled) {
            trace.setEnabled(it)
            enabled = it
            status = ""
        }
        Text("Включи запись, открой видео и дай ему воспроизвестись до двух минут после запуска. " +
            "Вернись сюда и скопируй отчёт. Он доступен до завершения работы приложения.",
            style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                status = if (copyPlaybackReport(context)) "Отчёт скопирован." else "Отчёт пока пуст."
            }) { Text("Скопировать отчёт") }
            TextButton(onClick = {
                trace.clear()
                status = "Отчёт очищен."
            }) { Text("Очистить") }
        }
        if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall)
    }
}
