// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ChannelAvatarResolverTest {
    private val channelId = "UC" + "a".repeat(22)
    private val original = "https://yt3.ggpht.com/real-channel-avatar=s160"

    @Test fun existingVerifiedSubscriptionAvatarDoesNotTriggerAnotherRequest() = runBlocking {
        var calls = 0
        val resolver = ChannelAvatarResolver({ calls++; original })
        assertEquals(original, resolver.resolve(channelId, original))
        assertEquals(0, calls)
        assertEquals("Канал", watchChannelLabel(null))
        assertEquals("Канал", watchChannelLabel("  "))
        assertEquals("Science Channel", watchChannelLabel(" Science Channel "))
    }

    @Test fun invalidChannelOrUnsafeAvatarNeverStartsARequest() = runBlocking {
        var calls = 0
        val resolver = ChannelAvatarResolver({ calls++; "http://untrusted.example/avatar.png" })
        assertNull(resolver.resolve("bad-channel", null))
        assertNull(resolver.resolve(null, null))
        assertNull(resolver.resolve(channelId, "https://evil.example/avatar.png"))
        assertEquals(1, calls)
        assertNull(resolver.resolve(channelId))
        assertEquals(1, calls) // Unsafe response is negatively cached.
    }

    @Test fun successfulLookupsAreCachedAndExpireWithoutPersistingAnything() = runBlocking {
        var time = 2_000_000L
        var calls = 0
        val resolver = ChannelAvatarResolver({ calls++; original }, now = { time })
        assertEquals(original, resolver.resolve(channelId))
        assertEquals(original, resolver.resolve(channelId))
        assertEquals(1, calls)
        time += 24 * 60 * 60_000L + 1
        assertEquals(original, resolver.resolve(channelId))
        assertEquals(2, calls)
    }

    @Test fun failuresHaveShortBackoffThenRecoverToOriginalAvatar() = runBlocking {
        var time = 2_000_000L
        var calls = 0
        val resolver = ChannelAvatarResolver({
            calls++
            if (calls == 1) throw IllegalStateException("network offline")
            original
        }, now = { time })
        assertNull(resolver.resolve(channelId))
        assertNull(resolver.resolve(channelId))
        assertEquals(1, calls)
        time += 10 * 60_000L + 1
        assertEquals(original, resolver.resolve(channelId))
        assertEquals(2, calls)
    }

    @Test fun concurrentWatchRendersShareOneChannelLookup() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var calls = 0
        val resolver = ChannelAvatarResolver({
            calls++
            entered.complete(Unit)
            release.await()
            original
        })
        val first = async(Dispatchers.Default) { resolver.resolve(channelId) }
        entered.await()
        val second = async(Dispatchers.Default) { resolver.resolve(channelId) }
        release.complete(Unit)
        assertEquals(original, first.await())
        assertEquals(original, second.await())
        assertEquals(1, calls)
    }
}
