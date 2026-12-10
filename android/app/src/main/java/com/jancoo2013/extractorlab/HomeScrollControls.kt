// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

internal fun showHomeScrollTop(
    firstIndex: Int, firstOffset: Int, itemStride: Int, viewport: Int, alreadyVisible: Boolean = false
): Boolean {
    if (firstIndex == 0 || itemStride <= 0 || viewport <= 0) return false
    val distance = firstIndex.toLong() * itemStride + firstOffset
    val threshold = if (alreadyVisible) 1.0 else 2.5
    return distance >= viewport * threshold
}

internal class HomeScrollToTop(private val impressions: HomeImpressions) {
    var active by mutableStateOf(false)
        private set

    suspend fun scroll(firstIndex: Int, jump: suspend (Int) -> Unit, animate: suspend (Int) -> Unit) {
        if (active || firstIndex == 0) return
        active = true
        impressions.pause()
        try {
            if (firstIndex > 8) jump(2)
            animate(0)
        } finally {
            active = false
        }
    }
}

@Composable
internal fun HomeScrollTopControl(list: LazyListState, motion: HomeScrollToTop, modifier: Modifier) {
    var visible by remember(list, motion) { mutableStateOf(false) }
    LaunchedEffect(list, motion) {
        snapshotFlow {
            if (motion.active || list.firstVisibleItemIndex == 0) return@snapshotFlow false
            val layout = list.layoutInfo
            val viewport = layout.viewportEndOffset - layout.viewportStartOffset
            val card = layout.visibleItemsInfo.firstOrNull { item ->
                val key = item.key as? String
                key != null && (NetworkPolicy.validId(key) || key.startsWith("resume:"))
            }
            // A continuation status item can fill the viewport at large font sizes.
            val stride = card?.let { it.size + layout.mainAxisItemSpacing } ?: viewport / 2
            showHomeScrollTop(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset, stride, viewport, visible)
        }.collect { visible = it }
    }
    val scope = rememberCoroutineScope()
    if (visible) HomeScrollTopButton(modifier) {
        scope.launch {
            motion.scroll(list.firstVisibleItemIndex, { list.scrollToItem(it) }, { list.animateScrollToItem(it) })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HomeFeedControls(library: Library, policy: LearningPolicy?, refreshEnabled: Boolean,
    onRefresh: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        val stacked = maxWidth < 300.dp * LocalDensity.current.fontScale
        FlowRow(
            Modifier.fillMaxWidth(),
            maxItemsInEachRow = if (stacked) 1 else 2,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ManualInterestsButton(library, policy, Modifier.weight(1.15f), featured = true)
            HomeRefreshButton(refreshEnabled, Modifier.weight(1f), onRefresh)
        }
    }
}
