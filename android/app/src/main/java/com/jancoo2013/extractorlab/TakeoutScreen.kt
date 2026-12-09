// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.jancoo2013.videoplayer.R

internal const val TAKEOUT_URL = "https://takeout.google.com/settings/takeout/custom/youtube"

@Composable
internal fun TakeoutDialog(viewModel: TakeoutViewModel, chooseFile: () -> Unit, showHome: () -> Unit) {
    val state by viewModel.ui.collectAsState()
    val current = state
    if (current == TakeoutUi.Closed) return
    val context = LocalContext.current
    var browserFailed by rememberSaveable { mutableStateOf(false) }
    var mode by rememberSaveable { mutableStateOf(TakeoutMode.MERGE) }
    Dialog(onDismissRequest = viewModel::close) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surface) {
            Column(
                Modifier.fillMaxWidth().studioPanel(radius = 28.dp).verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.takeout_title), style = MaterialTheme.typography.titleLarge)
                when (current) {
                    is TakeoutUi.Guide -> {
                        Text(stringResource(R.string.takeout_explain))
                        Text(stringResource(R.string.takeout_steps), style = MaterialTheme.typography.bodyMedium)
                        Text(stringResource(R.string.takeout_wait), style = MaterialTheme.typography.bodyMedium)
                        OutlinedButton(onClick = {
                            browserFailed = false
                            try {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(TAKEOUT_URL))
                                    .addCategory(Intent.CATEGORY_BROWSABLE))
                            } catch (_: ActivityNotFoundException) {
                                browserFailed = true
                            } catch (_: SecurityException) {
                                browserFailed = true
                            }
                        }) { Text(stringResource(R.string.takeout_open_google)) }
                        if (browserFailed) TakeoutError(R.string.takeout_no_browser)
                        if (current.issue != null) TakeoutError(current.issue.message)
                        if (current.shared == null) Button(onClick = chooseFile) {
                            Text(stringResource(R.string.takeout_choose))
                        } else {
                            Button(onClick = viewModel::loadShared) { Text(stringResource(R.string.takeout_shared)) }
                            OutlinedButton(onClick = chooseFile) { Text(stringResource(R.string.takeout_choose)) }
                        }
                        TextButton(onClick = viewModel::close) { Text(stringResource(R.string.takeout_close)) }
                    }
                    is TakeoutUi.Reading -> {
                        Text(if (current.records == 0) stringResource(R.string.takeout_reading)
                            else stringResource(R.string.takeout_reading_count, current.records))
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        TextButton(onClick = viewModel::close) { Text(stringResource(R.string.takeout_cancel)) }
                    }
                    TakeoutUi.Cancelling -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    is TakeoutUi.Review -> {
                        val preview = current.preview
                        val subscriptions = preview.subscriptions.size
                        var excludeWatches by remember(preview) { mutableStateOf(false) }
                        if (subscriptions > 0) {
                            Text(stringResource(R.string.takeout_import_subscriptions, subscriptions),
                                style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(R.string.takeout_subscriptions_detail), style = MaterialTheme.typography.bodySmall)
                        } else {
                            Text(stringResource(if (TakeoutKind.SUBSCRIPTION in preview.counts)
                                R.string.takeout_subscriptions_unreadable else R.string.takeout_subscriptions_missing),
                                style = MaterialTheme.typography.bodyMedium)
                            if (preview.topics.isNotEmpty()) Text(stringResource(R.string.takeout_subscriptions_separate),
                                style = MaterialTheme.typography.bodySmall)
                        }
                        if (preview.topics.isNotEmpty()) {
                            Text(stringResource(R.string.takeout_modes), style = MaterialTheme.typography.titleSmall)
                            Column(Modifier.selectableGroup()) {
                                for (choice in TakeoutMode.entries) {
                                    val label = if (choice == TakeoutMode.MERGE) R.string.takeout_merge else R.string.takeout_replace
                                    Row(Modifier.fillMaxWidth().selectable(
                                        selected = mode == choice, onClick = { mode = choice }, role = Role.RadioButton,
                                    ).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        RadioButton(selected = mode == choice, onClick = null)
                                        Text(stringResource(label))
                                    }
                                }
                            }
                            Text(stringResource(if (mode == TakeoutMode.MERGE) R.string.takeout_merge_detail
                                else R.string.takeout_replace_detail), style = MaterialTheme.typography.bodySmall)
                        }
                        if (preview.watchIds.size > 0) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = excludeWatches, onCheckedChange = { excludeWatches = it })
                                Column(Modifier.weight(1f)) {
                                    Text(stringResource(R.string.takeout_exclude_watched, preview.watchIds.size))
                                    Text(stringResource(R.string.takeout_watch_index_detail), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                        if (current.issue != null) TakeoutError(current.issue.message)
                        if (subscriptions > 0) {
                            // The explicit button label is the user's consent. No hidden opt-in.
                            Button(onClick = { viewModel.confirm(mode, true, excludeWatches) }) {
                                Text(stringResource(when {
                                    excludeWatches -> R.string.takeout_save_with_index_and_subscriptions
                                    preview.topics.isEmpty() -> R.string.takeout_save_subscriptions
                                    else -> R.string.takeout_save_both
                                }, subscriptions))
                            }
                            if (preview.canConfirm(false, excludeWatches)) OutlinedButton(
                                onClick = { viewModel.confirm(mode, false, excludeWatches) }) {
                                Text(stringResource(if (excludeWatches) R.string.takeout_save_with_index
                                    else R.string.takeout_save_interests_only))
                            }
                        } else if (preview.canConfirm(false, excludeWatches)) {
                            Button(onClick = { viewModel.confirm(mode, false, excludeWatches) }) {
                                Text(stringResource(if (excludeWatches) R.string.takeout_save_with_index
                                    else R.string.takeout_save_interests_only))
                            }
                        } else {
                            Text(stringResource(R.string.takeout_empty))
                            OutlinedButton(onClick = { viewModel.chooseAnother(); chooseFile() }) {
                                Text(stringResource(R.string.takeout_choose))
                            }
                        }
                        // Show statistics below the import controls, even for archives with many topics.
                        TakeoutStatistics(preview)
                        TextButton(onClick = viewModel::close) { Text(stringResource(R.string.takeout_close)) }
                    }
                    TakeoutUi.Applying -> {
                        Text(stringResource(R.string.takeout_saving))
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    TakeoutUi.AskRemoval, TakeoutUi.RemovalFailed -> {
                        Text(stringResource(R.string.takeout_remove_detail))
                        if (current == TakeoutUi.RemovalFailed) TakeoutError(R.string.takeout_read_error)
                        Button(onClick = viewModel::remove) { Text(stringResource(R.string.takeout_remove)) }
                        TextButton(onClick = viewModel::close) { Text(stringResource(R.string.takeout_cancel)) }
                    }
                    is TakeoutUi.Imported -> {
                        current.subscriptionsAdded?.let { Text(stringResource(R.string.takeout_subscriptions_added, it)) }
                        if (current.importedWatchIndex) Text(stringResource(R.string.takeout_watch_index_saved))
                        if (current.importedTopics) Text(stringResource(when {
                            !current.changed -> R.string.takeout_no_change
                            !current.active -> R.string.takeout_saved_inactive
                            else -> R.string.takeout_success
                        }))
                        Button(onClick = { viewModel.close(); showHome() }) { Text(stringResource(R.string.takeout_home)) }
                        OutlinedButton(onClick = { viewModel.chooseAnother(); chooseFile() }) {
                            Text(stringResource(R.string.takeout_choose))
                        }
                        TextButton(onClick = viewModel::close) { Text(stringResource(R.string.takeout_close)) }
                    }
                    TakeoutUi.Removed -> {
                        Text(stringResource(R.string.takeout_removed))
                        TextButton(onClick = viewModel::close) { Text(stringResource(R.string.takeout_close)) }
                    }
                    TakeoutUi.Closed -> Unit
                }
            }
        }
    }
}

@Composable
private fun TakeoutStatistics(preview: TakeoutPreview) {
    Text(stringResource(R.string.takeout_file_read), style = MaterialTheme.typography.titleSmall)
    val russian = LocalConfiguration.current.locales[0].language == "ru"
    val resources = mapOf(
        TakeoutKind.SUBSCRIPTION to R.string.takeout_count_subs, TakeoutKind.WATCH to R.string.takeout_count_watch,
        TakeoutKind.SEARCH to R.string.takeout_count_search, TakeoutKind.LIKE to R.string.takeout_count_likes,
        TakeoutKind.SAVED to R.string.takeout_count_saved,
    )
    for ((kind, label) in resources) {
        val count = preview.counts[kind] ?: if (kind == TakeoutKind.WATCH || kind == TakeoutKind.SUBSCRIPTION) 0 else continue
        Text(stringResource(label, count))
    }
    Text(stringResource(R.string.takeout_count_topics, preview.topics.size))
    val strongest = preview.topics.values.maxOfOrNull { it.relevance } ?: 0.0
    if (strongest > 0.0) {
        Text(stringResource(R.string.takeout_relative_importance), style = MaterialTheme.typography.bodySmall)
        preview.topics.entries.sortedByDescending { it.value.relevance }.forEach { (topic, weight) ->
            ManualInterests.importLabel(topic, russian)?.let { label ->
                val relative = kotlin.math.round(100 * weight.relevance / strongest).toInt()
                Text(stringResource(R.string.takeout_topic_weight, label, relative))
            }
        }
    }
    Text(stringResource(R.string.takeout_count_skipped, preview.skipped, preview.unsupportedFiles))
}

@Composable
private fun TakeoutError(message: Int) {
    Text(stringResource(message), color = MaterialTheme.colorScheme.error)
}

private val TakeoutIssue.message: Int get() = when (this) {
    TakeoutIssue.UNSUPPORTED -> R.string.takeout_unsupported
    TakeoutIssue.EMPTY -> R.string.takeout_empty
    TakeoutIssue.INVALID -> R.string.takeout_invalid
    TakeoutIssue.LIMIT -> R.string.takeout_limit
    TakeoutIssue.READ -> R.string.takeout_read_error
}
