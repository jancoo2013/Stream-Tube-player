// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import org.schabi.newpipe.extractor.Page
import java.util.concurrent.Callable

internal class ProviderFailure(val code: String) : Exception(code)
internal suspend fun <T : Any> extract(trace: PlaybackTrace.Session? = null, action: () -> T): T {
    val job = currentCoroutineContext().job
    val result = runInterruptible(Dispatchers.IO) {
        LabProvider.runDiagnostic(Callable { action() }, { !job.isActive }, trace)
    }
    return result.value() ?: throw ProviderFailure(result.error() ?: "EMPTY")
}

// Continuations can include request bodies and cookies. Keep them only in memory.
internal class VideoPages(private val scope: CoroutineScope) {
    var items by mutableStateOf<List<LabProvider.Hit>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var partial by mutableStateOf(false)
        private set
    var more by mutableStateOf(false)
        private set
    var manualNext by mutableStateOf(false)
        private set
    private var continuation: Page? = null
    private var fetch: (suspend (Page?) -> LabProvider.SearchResult)? = null
    private var job: Job? = null
    private var retryRefresh = false
    private var generation = 0L

    fun clear() {
        retryRefresh = false
        generation++
        job?.cancel()
        job = null
        items = emptyList(); continuation = null; fetch = null
        loading = false; more = false; manualNext = false; error = null; partial = false
    }
    fun first(loader: suspend (Page?) -> LabProvider.SearchResult) {
        clear()
        fetch = loader
        more = true
        next()
    }
    fun refresh() = loadPage(replace = true)
    fun next() = loadPage(replace = false)
    fun retry() = loadPage(replace = retryRefresh)

    private fun loadPage(replace: Boolean) {
        val loader = fetch ?: return
        if (loading || (!replace && !more)) return
        val ticket = generation
        val cursor = if (replace) null else continuation
        loading = true
        retryRefresh = replace
        error = null
        job = scope.launch {
            try {
                val result = loader(cursor)
                if (ticket != generation) return@launch
                if (result.errors() > 0 && (result.hits().isEmpty() || (replace && items.isNotEmpty()))) {
                    throw ProviderFailure(result.firstError() ?: "PARSING")
                }
                val previous = if (replace) emptyList() else items
                val merged = (previous + result.hits()).distinctBy { it.id() }
                partial = result.errors() > 0 || (!replace && partial)
                manualNext = merged.size == previous.size
                items = merged
                continuation = result.next()
                more = continuation != null && !sameCursor(cursor, continuation)
            } catch (cancel: CancellationException) { throw cancel }
            catch (failure: Exception) {
                if (ticket == generation) error = (failure as? ProviderFailure)?.code ?: "NETWORK"
            } finally { if (ticket == generation) loading = false }
        }
    }
    private fun sameCursor(a: Page?, b: Page?): Boolean = a != null && b != null &&
        a.url == b.url && a.id == b.id && a.ids == b.ids && a.cookies == b.cookies && a.body.contentEquals(b.body)
}

internal fun LazyListScope.pageFooter(pages: VideoPages) {
    item {
        when {
            pages.loading -> LinearProgressIndicator()
            pages.error != null -> TextButton(onClick = pages::retry) { Text("Не удалось загрузить. Повторить") }
            pages.more && pages.manualNext -> TextButton(onClick = pages::next) { Text("Загрузить ещё") }
            pages.more -> LaunchedEffect(pages.items.size, pages.more) { pages.next() }
        }
    }
}
