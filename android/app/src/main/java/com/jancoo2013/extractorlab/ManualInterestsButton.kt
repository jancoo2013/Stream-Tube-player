package com.jancoo2013.extractorlab

import androidx.compose.foundation.layout.*
import com.jancoo2013.videoplayer.R
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
internal fun ManualInterestsButton(library: Library, policy: LearningPolicy?, modifier: Modifier = Modifier, featured: Boolean = false) {
    var open by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    if (featured) {
        HomeActionButton("Мои интересы", policy != null, onClick = { open = true },
            modifier = modifier, emphasized = true) {
            HomePreferenceIcon(R.drawable.ic_interests)
        }
    } else TextButton(enabled=policy!=null,onClick={open=true}) {
        Text("Мои интересы" + if(policy!=null && ManualInterests.active(policy.manualTopics).isNotEmpty())
            " · "+ManualInterests.active(policy.manualTopics).size else "")
    }
    if(open && policy!=null) {
        val savedTopics = policy.manualTopics
        val loaded by produceState<Pair<List<ManualTopic>, List<ManualTopic>>?>(null, policy.takeoutRevision, savedTopics) {
            try {
                value = library.read {
                    val automatic = ManualInterests.importedSliders(importedSignals(policy.takeoutRevision))
                        .filter { inferred -> savedTopics.none { it.id == inferred.id } }
                    val local = learned(System.currentTimeMillis(), policy.personal, includeTopicSuggestions = true)
                    // Do not let a neutral local suggestion reintroduce an imported topic
                    // below the owner's 50% display threshold.
                    val importedIds = importedSignals(policy.takeoutRevision).topics.keys
                    val existing = ManualInterests.editorTopics(savedTopics, automatic).map { it.id }.toSet()
                    automatic to local.localTopicSuggestions.filter { it.id !in existing && it.id !in importedIds }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep the manual editor usable if suggestions cannot load.
                value = emptyList<ManualTopic>() to emptyList()
            }
        }
        val ready = loaded
        if (ready == null) {
            AlertDialog(onDismissRequest = { open = false }, title = { Text("Мои интересы") },
                text = { CircularProgressIndicator() }, confirmButton = {})
            return
        }
        val (automatic, suggestions) = ready
        var topics by remember(savedTopics, automatic, suggestions) {
            mutableStateOf(ManualInterests.editorTopics(savedTopics, automatic) + suggestions)
        }
        var editedIds by remember(savedTopics, automatic, suggestions) { mutableStateOf(emptySet<String>()) }
        val suggestedIds = remember(suggestions) { suggestions.map { it.id }.toSet() }
        val inferredIds = remember(automatic) { automatic.map { it.id }.toSet() }
        var label by remember { mutableStateOf("") }
        var english by remember { mutableStateOf("") }
        var saving by remember { mutableStateOf(false) }
        val exclusiveTopic = ManualInterests.exclusiveTopic(topics)
        AlertDialog(onDismissRequest={if(!saving) open=false},title={Text("Мои интересы")},
            text={
                Column(Modifier.heightIn(max=450.dp).verticalScroll(rememberScrollState())) {
                    Text(
                        "0% — исключить тему. 5–95% — обычный приоритет, 50% — нейтрально. " +
                            "100% — исключительный приоритет. Лента показывает видео только по этой теме. " +
                            "Одновременно только одна тема может иметь 100%. Чтобы выбрать другую, снизь текущую ниже 100%."
                    )
                    if (topics.isEmpty()) Text("Интересов пока нет. Они появятся по мере твоих просмотров и поисков. Можно добавить свою тему вручную.")
                    if (inferredIds.isNotEmpty()) Text("Темы из YouTube уже влияют на рекомендации. Показаны темы с относительной оценкой от 50%. Изменение ползунка задаёт собственный приоритет.")
                    if (suggestedIds.isNotEmpty()) Text("Новые темы предложены на основе твоих действий. Пока их вес 50%, они не меняют приоритет.")
                    if (exclusiveTopic != null) {
                        Text(
                            "${exclusiveTopic.label} — исключительный приоритет. Для остальных тем максимум — 95%.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if (policy.hadMultipleExclusiveTopics) {
                        Text(
                            "В сохранённых настройках было несколько тем по 100%. У первой осталось 100%, " +
                                "другие значения 100% снижены до 95%. Изменения запишутся при сохранении.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if(!policy.personal) Text("Персонализация выключена. Включи её, чтобы применить эти веса.")
                    Spacer(Modifier.height(8.dp))
                    topics.forEach { topic -> key(topic.id) {
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(topic.label)
                                if (topic.id in inferredIds && topic.id !in editedIds) Text("Из YouTube", style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary)
                            }
                            Text("${topic.weight}%")
                            if(topic.custom) TextButton(onClick={topics=topics.filterNot { it.id==topic.id }}) {Text("Удалить")}
                        }
                        val maxWeight = ManualInterests.maxWeight(topics, topic.id)
                        Slider(
                            value = topic.weight.toFloat(),
                            onValueChange = { value ->
                                val step = ManualInterests.WEIGHT_STEP
                                val weight = (value / step).roundToInt() * step
                                val updated = ManualInterests.withWeight(topics, topic.id, weight)
                                if (updated != topics) editedIds = editedIds + topic.id
                                topics = updated
                            },
                            valueRange = 0f..maxWeight.toFloat(),
                            steps = maxWeight / ManualInterests.WEIGHT_STEP - 1
                        )
                    } }
                    HorizontalDivider()
                    if(topics.count { it.custom }<ManualInterests.MAX_CUSTOM) {
                        OutlinedTextField(value=label,onValueChange={label=it.take(80)},label={Text("Своя тема")},singleLine=true,modifier=Modifier.fillMaxWidth())
                        OutlinedTextField(value=english,onValueChange={english=it.take(120)},label={Text("Запрос на английском (необязательно)")},singleLine=true,modifier=Modifier.fillMaxWidth())
                        TextButton(enabled=label.isNotBlank() && topics.none { it.label.equals(label.trim(),ignoreCase=true) },onClick={
                            topics=topics+ManualInterests.custom(label,english); label=""; english=""
                        }) {Text("Добавить тему")}
                    }
                    TextButton(onClick={
                        editedIds = editedIds + topics.map { it.id }
                        topics=topics.map { it.copy(weight=50) }
                    }) {Text("Сбросить веса до 50%")}
                    Text("Темы определяются по названию и доступным метаданным. Отдельные поисковые запросы по темам отправляются YouTube; профиль хранится на телефоне.",style=MaterialTheme.typography.bodySmall)
                }
            },confirmButton={TextButton(enabled=!saving,onClick={
                saving=true
                val encoded=ManualInterests.encode(ManualInterests.editorOverrides(topics, automatic, suggestions, editedIds))
                scope.launch {
                    try { library.change { recSetting("manualTopics",encoded) }; open=false }
                    finally { saving=false }
                }
            }) {Text("Сохранить")}},dismissButton={TextButton(enabled=!saving,onClick={open=false}){Text("Отмена")}})
    }
}
