package com.jancoo2013.extractorlab

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.extractor.channel.ChannelInfoItem

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChannelSearchTest {
    private val name = "Маяк знаний"

    @Test fun exactNativeChannelBeatsPartialNamesAndKeepsMetadata() {
        val root = "https://www.youtube.com/channel/"
        val exactId = "UC" + "b".repeat(22)
        val official = ChannelInfoItem(0, root + exactId, name)
        official.subscriberCount = 1234
        val fan = ChannelInfoItem(0, root + "UC" + "a".repeat(22), "$name — архив")
        val invalid = ChannelInfoItem(0, "https://example.com/channel/invalid", name)
        val results = listOf(invalid, fan, official)
        val match = LabProvider.bestChannel("  МАЯК  знаний ", results).get()
        assertEquals(exactId, match.id())
        assertEquals(name, match.name())
        assertEquals(1234L, match.subscribers())
        assertFalse(LabProvider.bestChannel("другая тема", results).isPresent)
    }

    @Test fun refreshFailureKeepsChannelAndNewQueryRejectsStaleResponse() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val gate = CompletableDeferred<Unit>()
        val match = LabProvider.ChannelMatch("id", name, null, -1)
        var calls = 0
        val search = SearchChannel(scope) {
            when (++calls) {
                1 -> match
                2 -> throw ProviderFailure("TIMEOUT")
                3 -> { withContext(NonCancellable) { gate.await() }; match }
                else -> null
            }
        }
        search.search(name)
        search.search(name)
        assertEquals(match, search.match)
        assertTrue(search.failed)
        search.search(name)
        search.search(name)
        assertEquals(3, calls)
        search.search("новый запрос")
        gate.complete(Unit)
        assertNull(search.match)
        assertFalse(search.loading)
        assertFalse(search.failed)
        scope.cancel()
    }
}
