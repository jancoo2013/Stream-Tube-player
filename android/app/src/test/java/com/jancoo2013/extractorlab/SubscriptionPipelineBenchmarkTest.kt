// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.content.Context
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Copied unchanged onto vc27 in CI: exercises each revision's real refresh/candidate code. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SubscriptionPipelineBenchmarkTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private fun channel(n: Int) = "UC" + n.toString().padStart(22,'0')
    @Test fun fixedCatalogComparison() = runBlocking {
        for (size in listOf(10,50,100,500)) {
            val lib = Library(context,"rec02b-pipeline-benchmark-$size.db")
            val start = 500 * DAY_MS
            lib.change { repeat(size) { n -> subscribe(LabProvider.Channel(channel(n),"Channel $n",null,null,null,-1,null,false),start) } }
            val channels = mutableSetOf<String>()
            val videos = mutableSetOf<String>()
            var channelRequests = 0
            var totalRequests = 0
            var now = start
            val begin = System.nanoTime()
            val latencies = mutableListOf<Long>()
            repeat(600) { cycle ->
                now = start + cycle * 150_000L
                val tick = System.nanoTime()
                val outcome = refreshRecommendations(lib,true,{now},{ source ->
                    totalRequests++
                    val id = if (source.startsWith("channel:")) source.substringAfter(':') else channel(999)
                    if (source.startsWith("channel:")) { channelRequests++; channels += id }
                    val hits = (0..7).map { index ->
                        val video = (id.takeLast(6).toInt() * 10 + index).toString().padStart(11,'0')
                        if (source.startsWith("channel:")) videos += video
                        LabProvider.Hit(video,"Quantum physics science subject${id.takeLast(6)} episode$index","Channel",null,300,0,null,id,start)
                    }
                    LabProvider.SearchResult(hits,hits.size,hits.size,0,null,null)
                })
                assertTrue(outcome.requests <= 3)
                assertEquals(0,outcome.failures)
                latencies += (System.nanoTime() - tick) / 1_000_000
            }
            val pipelineMs = (System.nanoTime() - begin) / 1_000_000
            val before = lib.read { recommendations(now=now).rows }
            val cacheRows = lib.read { feed().size + rows("SELECT count(*) FROM rec_cache") { it.getInt(0) }.single() }
            refreshRecommendations(lib,true,{now + 3_600_000},{ throw java.io.IOException("fixture offline") })
            val after = lib.read { recommendations(now=now + 3_600_000).rows }
            val retained = before.map { it.hit.id() }.toSet().intersect(after.map { it.hit.id() }.toSet()).size
            assertEquals(before.map { it.hit.id() }.toSet(),after.map { it.hit.id() }.toSet())
            val report = JSONObject().put("subscriptions",size).put("cycles",600)
                .put("uniqueChannels",channels.size).put("uniqueVideos",videos.size)
                .put("coveragePercent",100.0 * channels.size / size)
                .put("top60Channels",before.map { it.hit.channelId() }.distinct().size)
                .put("channelOperations",channelRequests).put("totalOperations",totalRequests)
                .put("cacheRows",cacheRows).put("offlineRetained",retained).put("offlineBefore",before.size)
                .put("pipelineCpuWallMs",pipelineMs).put("refreshMedianCpuWallMs",latencies.sorted()[latencies.size/2])
            println("REC02B_BENCHMARK $report")
        }
    }
}
