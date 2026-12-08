// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import java.util.Locale
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.jancoo2013.videoplayer.R

@Composable
internal fun Option(label: String, checked: Boolean, enabled: Boolean = true, set: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = set, enabled = enabled)
    }
}

@Composable
internal fun SettingsPage(
    library: Library,
    version: String,
    diagnostic: String,
    pipAvailable: Boolean,
    onReplayOnboarding: () -> Unit,
    onImportYoutube: () -> Unit,
    onRemoveImported: () -> Unit,
    appearanceStore: AppearanceStore
) {
    val prefs by library.preferences.collectAsState()
    val saved = prefs ?: return
    val policy by library.recPolicy.collectAsState()
    val savedPolicy = policy ?: return
    val hasImport by produceState(false, savedPolicy.takeoutRevision) {
        value = library.read { hasTakeout() }
    }
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf(saved) }
    var draftPolicy by remember { mutableStateOf(savedPolicy) }
    var appearance by remember { mutableStateOf(appearanceStore.current) }
    var editingAccent by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var versionTaps by remember { mutableIntStateOf(0) }
    var diagnostics by remember { mutableStateOf(false) }
    val dirty = draft != saved || appearance != appearanceStore.current ||
        draftPolicy.personal != savedPolicy.personal || draftPolicy.learning != savedPolicy.learning ||
        draftPolicy.exploration != savedPolicy.exploration
    if (editingAccent) AccentColorDialog(
        initialRgb = appearance.accentRgb,
        onDismiss = { editingAccent = false },
        onConfirm = { rgb ->
            appearance = appearance.copy(accentRgb = rgb)
            editingAccent = false
        }
    )
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Настройки", style = MaterialTheme.typography.titleLarge)
            OutlinedButton(onClick = onReplayOnboarding, enabled = !saving && !dirty) {
                Text("Как пользоваться приложением")
            }
            StudioSection(stringResource(R.string.takeout_settings_section)) {
                OutlinedButton(onClick = onImportYoutube, enabled = !saving && !dirty) {
                    Text(stringResource(R.string.takeout_title))
                }
                if (hasImport) TextButton(onClick = onRemoveImported, enabled = !saving && !dirty) {
                    Text(stringResource(R.string.takeout_remove))
                }
            }
            StudioSection("Оформление") {
            Option("Тёмная тема", appearance.darkTheme, !saving) { appearance = appearance.copy(darkTheme = it) }
            OutlinedButton(onClick = { editingAccent = true }, enabled = !saving) {
                Box(Modifier.size(20.dp).background(Color(0xFF000000.toInt() or appearance.accentRgb), CircleShape))
                Spacer(Modifier.width(8.dp))
                Text("Цвет акцента · " + String.format(Locale.ROOT, "#%06X", appearance.accentRgb))
            }
            Text("Выбери цвет касанием на палитре; яркость регулируется отдельно.", style = MaterialTheme.typography.bodySmall)
            }
            StudioSection("Воспроизведение") {
            ChoiceMenu("Предпочтительное качество · до " + draft.quality + "p", Preferences.qualities,
                { it.toString() + "p" }) { if (!saving) draft = draft.copy(quality = it) }
            ChoiceMenu("Скорость по умолчанию · " + speedLabel(draft.speed), Preferences.speeds, ::speedLabel) {
                if (!saving) draft = draft.copy(speed = it)
            }
            Option("Фоновое воспроизведение", draft.background, !saving) { draft = draft.copy(background = it) }
            Option("Только звук в фоне", draft.audioOnly, draft.background && !saving) { draft = draft.copy(audioOnly = it) }
            Option("Картинка в картинке", draft.pip, pipAvailable && !saving) { draft = draft.copy(pip = it) }
            if (!pipAvailable) Text("Мини-плеер недоступен в системных настройках устройства.")
            }
            PlaybackDiagnosticsSettings()
            StudioSection("SponsorBlock") {
            Option("Пропуск сегментов SponsorBlock", draft.sponsors, !saving) { draft = draft.copy(sponsors = it) }
            Text("Метки предоставляет внешний сервис SponsorBlock. Приложение запрашивает их по префиксу хеша видео. Выбор категорий и пропуск происходят на устройстве.",
                style = MaterialTheme.typography.bodySmall)
            for ((category, label) in Preferences.supportedCategories) {
                Option(label, category in draft.categories, draft.sponsors && !saving) { enabled ->
                    draft = draft.copy(categories = if (enabled) draft.categories + category else draft.categories - category)
                }
            }
            }
            Column(Modifier.fillMaxWidth().studioPanel().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PersonalizationSettings(library, draftPolicy, { if (!saving) draftPolicy = it }, diagnostics)
            }
            HistoryClear(library)
            Text("Stream Tube " + version, Modifier.clickable {
                versionTaps++
                if (versionTaps >= 7) { diagnostics = !diagnostics; versionTaps = 0 }
            }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (diagnostics) {
                Text("Техническая диагностика", style = MaterialTheme.typography.titleMedium)
                Text("Android " + android.os.Build.VERSION.SDK_INT)
                Text(diagnostic.ifBlank { "Запросы к экстрактору ещё не выполнялись." })
                PlaybackTrafficDetails()
            }
        }
        if (dirty) Text("Изменения не сохранены.", style = MaterialTheme.typography.bodySmall)
        if (error) Text("Не удалось сохранить настройки. Повтори попытку.", color = MaterialTheme.colorScheme.error)
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(modifier = Modifier.weight(1f), enabled = dirty && !saving, onClick = {
                draft = saved
                draftPolicy = savedPolicy
                appearance = appearanceStore.current
                error = false
            }) { Text("Отмена") }
            Button(modifier = Modifier.weight(1f), enabled = dirty && !saving, onClick = {
                val next = draft
                val nextPolicy = draftPolicy
                val nextAppearance = appearance
                saving = true
                error = false
                scope.launch {
                    try {
                        library.saveSettings(next, nextPolicy.personal, nextPolicy.learning, nextPolicy.exploration)
                        appearanceStore.save(nextAppearance)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        error = true
                    } finally {
                        saving = false
                    }
                }
            }) { Text(if (saving) "Сохранение…" else "Сохранить") }
        }
    }
}

@Composable
private fun PlaybackTrafficDetails() {
    val traffic by produceState(PlaybackTraffic.totals.snapshot()) {
        while (true) {
            value = PlaybackTraffic.totals.snapshot()
            kotlinx.coroutines.delay(1_000L)
        }
    }
    fun mib(bytes: Long): String = String.format(java.util.Locale.getDefault(), "%.2f МиБ", bytes / 1048576.0)
    HorizontalDivider()
    Text("Медиатрафик с запуска приложения", style = MaterialTheme.typography.titleMedium)
    Text("На экране: видео " + mib(traffic.foregroundVideo) + " · звук " + mib(traffic.foregroundAudio))
    Text("В фоне: видео " + mib(traffic.backgroundVideo) + " · звук " + mib(traffic.backgroundAudio))
    Text("Совмещённый поток: на экране " + mib(traffic.foregroundCombined) +
        " · в фоне " + mib(traffic.backgroundCombined))
    Text("Учитываются полученные по сети данные медиапотоков. Поиск, обложки и сетевые накладные расходы не включены. Для совмещённого потока отдельно измерить видео и звук нельзя.",
        style = MaterialTheme.typography.bodySmall)
}
