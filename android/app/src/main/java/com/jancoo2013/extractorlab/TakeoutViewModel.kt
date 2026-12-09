// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.app.Application
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.net.ConnectivityManager
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

internal sealed interface TakeoutUi {
    data object Closed : TakeoutUi
    data class Guide(val shared: Uri? = null, val issue: TakeoutIssue? = null) : TakeoutUi
    data class Reading(val records: Int = 0) : TakeoutUi
    data object Cancelling : TakeoutUi
    data class Review(val preview: TakeoutPreview, val issue: TakeoutIssue? = null) : TakeoutUi
    data object Applying : TakeoutUi
    data object AskRemoval : TakeoutUi
    data object RemovalFailed : TakeoutUi
    data class Imported(val active: Boolean, val changed: Boolean, val subscriptionsAdded: Int? = null,
        val importedTopics: Boolean = true, val importedWatchIndex: Boolean = false) : TakeoutUi
    data object Removed : TakeoutUi
}

internal class TakeoutViewModel(application: Application) : AndroidViewModel(application) {
    private val resolver = application.contentResolver
    private val preferences = application.getSharedPreferences("takeout_pending", Application.MODE_PRIVATE)
    private val cache = application.cacheDir
    private val connectivity = application.getSystemService(ConnectivityManager::class.java)
    private val library by lazy { Library.get(application) }
    private val state = MutableStateFlow<TakeoutUi>(TakeoutUi.Closed)
    val ui = state.asStateFlow()

    private var restored = false
    private var readJob: Job? = null
    private var selected: Uri? = null

    fun restore(shared: Uri?) {
        if (restored) return
        restored = true
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                cache.listFiles()?.filter { it.name.startsWith(LEGACY_STAGING_PREFIX) }?.forEach(File::delete)
                // Clear the previous implementation's persisted file URI and grant.
                // Current imports keep access only until the activity is closed.
                preferences.getString(PENDING_URI, null)?.let { stored ->
                    preferences.edit().remove(PENDING_URI).commit()
                    runCatching {
                        resolver.releasePersistableUriPermission(Uri.parse(stored),
                            Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                }
            }
            if (state.value != TakeoutUi.Closed) return@launch
            if (shared != null) offerShared(shared)
        }
    }

    fun offerShared(uri: Uri) {
        if (state.value == TakeoutUi.Closed && eligibleTakeoutUri(uri)) state.value = TakeoutUi.Guide(shared = uri)
    }

    fun open() {
        if (state.value == TakeoutUi.Closed) state.value = TakeoutUi.Guide()
    }

    fun select(uri: Uri?) {
        if (uri == null || (state.value !is TakeoutUi.Guide && state.value != TakeoutUi.Closed)) return
        if (eligibleTakeoutUri(uri)) analyze(uri)
        else state.value = TakeoutUi.Guide(issue = TakeoutIssue.READ)
    }

    fun loadShared() {
        val uri = (state.value as? TakeoutUi.Guide)?.shared ?: return
        analyze(uri)
    }

    private fun analyze(uri: Uri) {
        selected = uri
        state.value = TakeoutUi.Reading()
        readJob = viewModelScope.launch {
            val job = currentCoroutineContext()[Job]!!
            try {
                val preview = runInterruptible(Dispatchers.IO) {
                    val name = documentName(uri)
                    TakeoutArchive.parse(
                        open = { resolver.openInputStream(uri) ?: throw TakeoutException(TakeoutIssue.READ) },
                        name = name,
                        now = System.currentTimeMillis(),
                        checkpoint = { if (!job.isActive) throw CancellationException() },
                        progress = { count ->
                            state.update { if (it is TakeoutUi.Reading) TakeoutUi.Reading(count) else it }
                        },
                    )
                }
                state.value = TakeoutUi.Review(preview)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                forget(uri)
                state.value = TakeoutUi.Guide(issue = when (e) {
                    is TakeoutException -> e.issue
                    is java.io.FileNotFoundException, is SecurityException -> TakeoutIssue.READ
                    is java.util.zip.ZipException, is java.nio.charset.CharacterCodingException,
                    is android.util.MalformedJsonException, is java.io.EOFException, is IllegalStateException -> TakeoutIssue.INVALID
                    else -> TakeoutIssue.READ
                })
            }
        }
    }

    fun confirm(mode: TakeoutMode, importSubscriptions: Boolean = false, excludeImportedWatches: Boolean = false) {
        val review = state.value as? TakeoutUi.Review ?: return
        if (!review.preview.canConfirm(importSubscriptions, excludeImportedWatches)) return
        state.value = TakeoutUi.Applying
        val uri = selected
        viewModelScope.launch {
            try {
                var before = 0L
                var subscriptionsAdded = 0
                library.change {
                    before = policy().takeoutRevision
                    subscriptionsAdded = applyTakeout(review.preview, mode, importSubscriptions, excludeImportedWatches)
                }
                val (policy, active) = library.read {
                    val current = policy()
                    current to importedSignals(current.takeoutRevision).eligibleTopics(current).isNotEmpty()
                }
                forget(uri)
                val changed = policy.takeoutRevision != before
                state.value = TakeoutUi.Imported(active, changed,
                    subscriptionsAdded.takeIf { importSubscriptions }, review.preview.topics.isNotEmpty(),
                    excludeImportedWatches && review.preview.watchIds.size > 0)
                if (connectivity?.activeNetwork != null) {
                    if (active && changed) fetchAfterImport(policy.takeoutRevision)
                    else if (subscriptionsAdded > 0) fetchAfterImport(null)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state.value = review.copy(issue = (e as? TakeoutException)?.issue ?: TakeoutIssue.READ)
            }
        }
    }

    private fun fetchAfterImport(revision: Long?) {
        viewModelScope.launch {
            try {
                refreshRecommendations(library, manual = false, importRevision = revision)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Home can retry discovery using the saved profile.
            }
        }
    }

    /** Return to file selection after an import or an empty preview. No file URI is retained. */
    fun chooseAnother() {
        if (state.value is TakeoutUi.Imported || state.value is TakeoutUi.Review) {
            forget(selected)
            state.value = TakeoutUi.Guide()
        }
    }

    fun askRemoval() {
        if (state.value == TakeoutUi.Closed) state.value = TakeoutUi.AskRemoval
    }

    fun remove() {
        if (state.value != TakeoutUi.AskRemoval && state.value != TakeoutUi.RemovalFailed) return
        state.value = TakeoutUi.Applying
        viewModelScope.launch {
            try {
                library.change { removeTakeout() }
                state.value = TakeoutUi.Removed
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                state.value = TakeoutUi.RemovalFailed
            }
        }
    }

    fun close() {
        when (state.value) {
            TakeoutUi.Applying, TakeoutUi.Cancelling -> return
            is TakeoutUi.Reading, is TakeoutUi.Review -> {
                val pending = readJob
                val uri = selected
                state.value = TakeoutUi.Cancelling
                pending?.cancel()
                viewModelScope.launch {
                    pending?.join()
                    forget(uri)
                    state.value = TakeoutUi.Closed
                }
            }
            else -> state.value = TakeoutUi.Closed
        }
    }

    private fun forget(uri: Uri?) {
        // The URI is never persisted; the system's transient read grant expires
        // automatically when the app/activity session ends.
        if (selected == uri) selected = null
    }

    private fun documentName(uri: Uri): String = try {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }?.take(1024).orEmpty()
    } catch (_: IllegalArgumentException) {
        // ZIP is recognized by its signature even without a display name.
        ""
    }

    private companion object {
        const val PENDING_URI = "selected_archive_uri"
        const val LEGACY_STAGING_PREFIX = "stream-takeout-preview-"
    }
}

internal fun eligibleTakeoutUri(uri: Uri): Boolean =
    uri.scheme == ContentResolver.SCHEME_CONTENT && !uri.authority.isNullOrBlank() && uri.toString().length <= 4096

internal fun takeoutShare(intent: Intent?): Uri? {
    if (intent?.action != Intent.ACTION_SEND ||
        intent.type !in setOf("application/zip", "application/x-zip-compressed") ||
        intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION == 0
    ) return null
    return try {
        intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)?.takeIf(::eligibleTakeoutUri)
    } catch (_: RuntimeException) {
        null
    }
}
