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

@Composable
internal fun LanguagePreferencesButton(library: Library, policy: LearningPolicy?, modifier: Modifier = Modifier, inOverflow: Boolean = false) {
    var open by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val languages = policy?.languages.orEmpty()
    val label = if (languages.isEmpty()) "Языки" else
        languages.take(2).joinToString(" › ", prefix = "Языки · ") { it.uppercase(java.util.Locale.ROOT) }
    if (inOverflow) {
        var menu by remember { mutableStateOf(false) }
        Box(modifier) {
            HomeIconControl("more", "Дополнительные настройки") { menu = true }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(label) },
                    leadingIcon = { HomePreferenceIcon(R.drawable.ic_languages) },
                    enabled = policy != null,
                    onClick = { menu = false; open = true }
                )
            }
        }
    } else {
        HomeActionButton(label, policy != null, onClick = { open = true }, modifier = modifier) {
            HomePreferenceIcon(R.drawable.ic_languages)
        }
    }
    if(open && policy!=null) {
        var selected by remember { mutableStateOf(policy.languages) }
        var unknown by remember { mutableStateOf(policy.unknownLanguage) }
        fun move(index:Int, direction:Int) {
            val other=index+direction
            if(other in selected.indices) selected=selected.toMutableList().apply {
                val old=this[index]; this[index]=this[other]; this[other]=old
            }
        }
        AlertDialog(onDismissRequest={open=false},title={Text("Языки видео")},
            text={
                Column(Modifier.heightIn(max=420.dp).verticalScroll(rememberScrollState())) {
                    Text("Выбери языки поиска и рекомендаций. Первый — основной, остальные встречаются реже. Пустой список означает все языки.")
                    Spacer(Modifier.height(8.dp))
                    selected.forEachIndexed { i,code ->
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                            Text("${i+1}. ${ContentLanguages.labels[code]}",Modifier.weight(1f))
                            TextButton(enabled=i>0,onClick={move(i,-1)}) {Text("↑")}
                            TextButton(enabled=i<selected.lastIndex,onClick={move(i,1)}) {Text("↓")}
                            TextButton(onClick={selected=selected-code}) {Text("×")}
                        }
                    }
                    HorizontalDivider()
                    ContentLanguages.labels.filterKeys { it !in selected }.forEach { (code,label) ->
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Checkbox(checked=false,onCheckedChange={if(it) selected=selected+code})
                            Text(label)
                        }
                    }
                    HorizontalDivider()
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Checkbox(checked=unknown,onCheckedChange={unknown=it})
                        Text("Показывать видео с неопределённым языком")
                    }
                    Text("При воспроизведении приоритет имеет язык аудиодорожки. До проверки потоков язык названия — только предположение; речь может отличаться.",style=MaterialTheme.typography.bodySmall)
                }
            },confirmButton={TextButton(onClick={
                val codes=selected.joinToString(",")
                val allow=unknown
                open=false
                scope.launch { library.change { recSetting("languages",codes); recSetting("unknownLanguage",allow.toString()); recSetting("languagePolicyVersion","2") } }
            }){Text("Сохранить")}},dismissButton={TextButton(onClick={open=false}){Text("Отмена")}})
    }
}
