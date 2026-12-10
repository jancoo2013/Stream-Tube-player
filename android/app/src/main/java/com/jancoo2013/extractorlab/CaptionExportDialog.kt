// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

// Only explicitly selected exports are kept in memory while the document picker is open.
// No subtitle contents are persisted in saved state or sent to external services automatically.
internal class CaptionExportViewModel : ViewModel() {
    private var pending: String? = null
    var saving by mutableStateOf(false)
        private set

    fun begin(text: String): Boolean {
        if (saving || text.isBlank()) return false
        pending = text
        saving = true
        return true
    }

    fun cancel() {
        pending = null
        saving = false
    }

    fun finish(context: Context, uri: Uri?) {
        val text = pending
        pending = null
        if (uri == null) { saving = false; return }
        val app = context.applicationContext
        if (text == null || uri.scheme != "content") {
            saving = false
            Toast.makeText(app, "Экспорт прерван. Повтори сохранение.", Toast.LENGTH_LONG).show()
            return
        }
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val output = app.contentResolver.openOutputStream(uri, "wt")
                        ?: throw IOException("No output stream")
                    output.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                }
                Toast.makeText(app, "Субтитры сохранены", Toast.LENGTH_SHORT).show()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Toast.makeText(app, "Не удалось сохранить субтитры", Toast.LENGTH_LONG).show()
            } finally {
                saving = false
            }
        }
    }
}

@Composable
internal fun CaptionExportButton(enabled: Boolean, onClick: () -> Unit) {
    TextButton(enabled = enabled, onClick = onClick,
        modifier = Modifier.heightIn(min = 48.dp).semantics { onClick(label = "Экспорт субтитров", action = null) },
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
        val color = LocalContentColor.current
        Canvas(Modifier.size(18.dp)) {
            val x = size.width
            val y = size.height
            val w = x * .08f
            drawLine(color, Offset(x * .5f, y * .1f), Offset(x * .5f, y * .68f), w, StrokeCap.Round)
            drawLine(color, Offset(x * .25f, y * .43f), Offset(x * .5f, y * .68f), w, StrokeCap.Round)
            drawLine(color, Offset(x * .75f, y * .43f), Offset(x * .5f, y * .68f), w, StrokeCap.Round)
            drawLine(color, Offset(x * .17f, y * .86f), Offset(x * .83f, y * .86f), w, StrokeCap.Round)
        }
        Spacer(Modifier.width(6.dp))
        Text("Экспорт")
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun CaptionExportDialog(
    videoId: String,
    tracks: List<LabProvider.Caption>,
    preferred: LabProvider.Caption?,
    saving: Boolean,
    onSave: (String, String, String) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    var track by remember(videoId, tracks) { mutableStateOf(preferred?.takeIf { it in tracks } ?: tracks.firstOrNull()) }
    var menu by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var result by remember(track, attempt) { mutableStateOf<ExportedCaptions?>(null) }
    var failed by remember(track, attempt) { mutableStateOf(false) }
    var message by remember(track, attempt) { mutableStateOf<String?>(null) }
    val chosen = track
    LaunchedEffect(videoId, chosen, attempt) {
        if (chosen == null) return@LaunchedEffect
        try {
            val cues = CaptionLoader.load(chosen.url())
            val formatted = withContext(Dispatchers.Default) {
                CaptionExport.format(cues.map { group ->
                    ExportCueGroup(group.startTimeUs, group.endTimeUs.takeUnless { it == C.TIME_UNSET },
                        group.cues.mapNotNull { it.text?.toString() })
                })
            }
            if (formatted.text.isBlank()) failed = true else result = formatted
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    fun label(t: LabProvider.Caption) = t.label() + if (t.automatic()) " (авто)" else ""
    AlertDialog(
        onDismissRequest = { if (!saving) onClose() },
        title = { Text("Экспорт субтитров") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (tracks.isEmpty()) {
                    Text("Для этого видео нет доступных субтитров.")
                } else {
                    Box {
                        TextButton(enabled = !saving, onClick = { menu = true }) {
                            Text("Язык · " + (chosen?.let { label(it) } ?: "Выбрать"))
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            tracks.forEach { t ->
                                DropdownMenuItem(text = { Text(label(t)) }, onClick = { menu = false; track = t })
                            }
                        }
                    }
                    if (failed) {
                        Text("Не удалось получить субтитры. Попробуй другой язык или обнови ссылки.",
                            color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = { attempt++ }) { Text("Повторить") }
                    } else if (result == null) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text("Загрузка субтитров…")
                    }
                    result?.let { data ->
                        TextButton(enabled = !saving && data.canSendText, onClick = {
                            try {
                                val clipboard = context.getSystemService(ClipboardManager::class.java)
                                    ?: throw IllegalStateException()
                                clipboard.setPrimaryClip(ClipData.newPlainText("Субтитры", data.text))
                                message = "Текст скопирован"
                            } catch (_: RuntimeException) { message = "Не удалось скопировать текст" }
                        }) { Text("Копировать весь текст") }
                        TextButton(enabled = !saving, onClick = {
                            chosen?.let { onSave("txt", CaptionExport.filename(videoId, it.language(), it.automatic(), "txt"), data.text) }
                        }) { Text("Сохранить TXT · без времени") }
                        TextButton(enabled = !saving && data.srt.isNotBlank(), onClick = {
                            chosen?.let { onSave("srt", CaptionExport.filename(videoId, it.language(), it.automatic(), "srt"), data.srt) }
                        }) { Text("Сохранить SRT · с временем") }
                        TextButton(enabled = !saving && data.canSendText, onClick = {
                            try {
                                val intent = Intent(Intent.ACTION_SEND).setType("text/plain")
                                    .putExtra(Intent.EXTRA_TEXT, data.text)
                                context.startActivity(Intent.createChooser(intent, "Поделиться субтитрами"))
                            } catch (_: RuntimeException) { message = "Не удалось открыть меню отправки" }
                        }) { Text("Поделиться текстом") }
                        if (!data.canSendText) Text("Текст слишком большой для буфера обмена или отправки. Сохрани его в файл TXT.",
                            style = MaterialTheme.typography.bodySmall)
                        if (data.srt.isBlank()) Text("Нет доступных временных отметок для SRT.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
                    message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            }
        },
        confirmButton = { TextButton(enabled = !saving, onClick = onClose) { Text("Закрыть") } }
    )
}
