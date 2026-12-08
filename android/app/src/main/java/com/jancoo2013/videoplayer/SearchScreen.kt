package com.jancoo2013.videoplayer

import android.text.Html
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun SearchScreen(onBack: () -> Unit) {
    // No rememberSaveable: credentials must not enter the saved-state Bundle.
    var key by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var submitted by remember { mutableStateOf("") }
    var page by remember { mutableStateOf<SearchPage?>(null) }
    var selected by remember { mutableStateOf<String?>(null) }
    var details by remember { mutableStateOf<VideoMetadata?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var call by remember { mutableStateOf<SearchCall?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current

    fun cancel() {
        call?.cancel()
        job?.cancel()
        call = null
        job = null
        busy = false
    }
    fun start(token: String?) {
        if (busy || !SearchRequest.validKey(key.trim()) || query.trim().length !in 1..200) return
        val q = if (token == null) query.trim() else submitted
        val credential = key.trim()
        selected = null; details = null
        if (token == null) { page = null; submitted = q }
        focus.clearFocus()
        error = null
        busy = true
        val request = SearchCall()
        call = request
        job = scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { request.execute(q, credential, token) }
                if (call === request) page = result
            } catch (e: CancellationException) {
                throw e
            } catch (e: SearchFailure) {
                if (call === request) error = e.code
            } catch (_: Exception) {
                if (call === request) error = "NETWORK"
            } finally {
                if (call === request) { busy = false; call = null; job = null }
            }
        }
    }
    fun openDetails(video: SearchVideo) {
        if (busy || !SearchRequest.validKey(key.trim())) return
        val credential = key.trim()
        focus.clearFocus()
        selected = video.id
        details = null
        error = null
        busy = true
        val request = SearchCall()
        call = request
        job = scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { request.metadata(video.id, credential) }
                if (call === request && selected == video.id) details = result
            } catch (e: CancellationException) {
                throw e
            } catch (e: SearchFailure) {
                if (call === request) error = e.code
            } catch (_: Exception) {
                if (call === request) error = "NETWORK"
            } finally {
                if (call === request) { busy = false; call = null; job = null }
            }
        }
    }
    DisposableEffect(Unit) { onDispose { cancel() } }
    BackHandler {
        if (selected != null) { cancel(); selected = null; details = null; error = null }
        else { cancel(); onBack() }
    }

    MaterialTheme(colorScheme = darkColorScheme()) {
        Surface(Modifier.fillMaxSize()) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().safeDrawingPadding(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = { cancel(); onBack() }) { Text(stringResource(R.string.search_back)) }
                        Text(stringResource(R.string.search_title), style = MaterialTheme.typography.headlineSmall)
                    }
                    Text(stringResource(R.string.search_key_help), style = MaterialTheme.typography.bodySmall)
                }
                item {
                    OutlinedTextField(
                        value = key,
                        onValueChange = { if (it.length <= 200) { key = it; page = null; selected = null; details = null; error = null } },
                        enabled = !busy, modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.search_key)) },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), singleLine = true
                    )
                    OutlinedTextField(
                        value = query,
                        onValueChange = { if (it.length <= 200) { query = it; page = null; selected = null; details = null; error = null } },
                        enabled = !busy, modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.search_query)) }, singleLine = true
                    )
                    Button(
                        onClick = { start(null) },
                        enabled = !busy && query.trim().isNotEmpty() && SearchRequest.validKey(key.trim()),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(stringResource(R.string.search_submit)) }
                    if (busy) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        OutlinedButton(onClick = { cancel() }) { Text(stringResource(R.string.search_cancel)) }
                    }
                    error?.let {
                        val label = when (it) {
                            "AUTH" -> R.string.search_error_auth
                            "QUOTA" -> R.string.search_error_quota
                            "NATIVE" -> R.string.search_error_native
                            "NETWORK" -> R.string.search_error_network
                            "VIDEO_UNAVAILABLE" -> R.string.metadata_unavailable
                            else -> R.string.search_error_other
                        }
                        Text(stringResource(label), color = MaterialTheme.colorScheme.error)
                    }
                    if (page?.items?.isEmpty() == true) Text(stringResource(R.string.search_empty))
                }
                items(page?.items.orEmpty(), key = { it.id }) { video ->
                    Column {
                        Text(Html.fromHtml(video.title, Html.FROM_HTML_MODE_LEGACY).toString(), style = MaterialTheme.typography.titleMedium)
                        Text(Html.fromHtml(video.channel, Html.FROM_HTML_MODE_LEGACY).toString(), style = MaterialTheme.typography.bodyMedium)
                        Text("ID: " + video.id, style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(
                            enabled = !busy,
                            onClick = {
                                if (selected == video.id && details != null) {
                                    selected = null; details = null; error = null
                                } else openDetails(video)
                            }
                        ) { Text(stringResource(if (selected == video.id && details != null) R.string.metadata_close else R.string.metadata_open)) }
                        if (selected == video.id) {
                            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                            details?.let { MetadataPanel(it) }
                            if (error != null) Text(stringResource(if (error == "VIDEO_UNAVAILABLE") R.string.metadata_unavailable else R.string.metadata_failed), color = MaterialTheme.colorScheme.error)
                        }
                        HorizontalDivider(Modifier.padding(top = 8.dp))
                    }
                }
                page?.next?.let { token ->
                    item {
                        OutlinedButton(onClick = { start(token) }, enabled = !busy && query.trim() == submitted) {
                            Text(stringResource(R.string.search_next))
                        }
                    }
                }
                item { Text(stringResource(R.string.search_no_playback), style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

@Composable
private fun MetadataPanel(m: VideoMetadata) {
    val unknown = stringResource(R.string.metadata_unknown)
    val duration = m.durationSeconds?.let {
        val h = it / 3600
        val min = (it % 3600) / 60
        val sec = it % 60
        if (h > 0) "%d:%02d:%02d".format(java.util.Locale.ROOT, h, min, sec)
        else "%d:%02d".format(java.util.Locale.ROOT, min, sec)
    } ?: unknown
    Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(m.title, style = MaterialTheme.typography.titleMedium)
        Text(m.channel)
        Text(stringResource(R.string.metadata_duration, duration))
        Text(stringResource(R.string.metadata_date, m.publishedAt ?: unknown))
        Text(stringResource(R.string.metadata_views, m.viewCount ?: unknown))
        Text(stringResource(R.string.metadata_likes, m.likeCount ?: unknown))
        Text(stringResource(R.string.metadata_comments, m.commentCount ?: unknown))
        Text(stringResource(R.string.metadata_embed, when (m.embeddable) {
            true -> stringResource(R.string.metadata_yes)
            false -> stringResource(R.string.metadata_no)
            null -> unknown
        }))
        when (m.broadcast) {
            "live" -> Text(stringResource(R.string.metadata_live))
            "upcoming" -> Text(stringResource(R.string.metadata_upcoming))
        }
        Text(stringResource(R.string.metadata_description), style = MaterialTheme.typography.titleSmall)
        Text(m.description ?: unknown, style = MaterialTheme.typography.bodyMedium)
    }
}
