// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import com.jancoo2013.extractorlab.discovery.semantic.SemanticPreference
import com.jancoo2013.extractorlab.discovery.semantic.TopicVerdict
import java.io.File
import java.util.Locale
import kotlin.math.*
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Fixed, synthetic latent relevance and noisy evidence. No real engagement claims. */
internal class AdaptiveRankingBenchmark {
    private val now = 200L * RecommendationModel.DAY
    private val topics = listOf("optics", "astronomy", "machining", "history", "music", "cooking", "economics", "biology")
    private val variants = listOf("A", "B", "C", "D", "D-no-semantic", "D-no-graph", "D-no-novelty", "D-no-diversity")
    private val scenarios = listOf("new", "sparse", "mature", "multilingual", "weak", "contradictory",
        "shift", "large-subscriptions", "misleading", "repetitive", "exclusive", "multiple-exclusions")
    private data class Label(val grade: Int, val topic: Int, val eligible: Boolean)
    private data class Fixture(
        val candidates: List<RankingCandidate>, val facts: Map<String, RankingFacts>,
        val labels: Map<String, Label>, val preferences: List<SemanticPreference>,
        val profile: RecommendationModel.Profile, val settings: RankingSettings,
        val languages: List<String>,
    ) {
        fun policy(revision: Long = 1) = RankingPolicySnapshot(1,revision,languages,preferences,
            emptySet(),emptySet(),facts)
    }
    private fun fixture(seed: Int, scenario: String, n: Int, extraInterests: Int = 0): Fixture {
        val random = Random(seed)
        val preferred = if (scenario == "shift") setOf(2,3) else setOf(0,1)
        val historyTopics = if (scenario == "shift") listOf(0,1) else preferred.toList()
        val historyN = when(scenario) { "new" -> 0; "sparse" -> 3; else -> 40 }
        val profile = RecommendationModel.Profile((0 until historyN).map { i ->
            val t = historyTopics[i % historyTopics.size]
            val item = RecommendationModel.item("history-$i","old-$t",
                topics[t]+" introduction tutorial", "technical lecture", "en", 600, now-2*RecommendationModel.DAY)
            RecommendationModel.Evidence(item, 1.5, now - (i%14)*RecommendationModel.DAY)
        },now)
        val preferences = when(scenario) {
            "exclusive" -> listOf(SemanticPreference("t0",100))
            "contradictory" -> listOf(SemanticPreference("t0",100), SemanticPreference("cross",0))
            "multiple-exclusions" -> listOf(SemanticPreference("t2",0),SemanticPreference("t3",0))
            "weak" -> listOf(SemanticPreference("t1",60))
            else -> emptyList()
        } + (0 until extraInterests).map { SemanticPreference("extra-$it", 55) }
        val languages = if (scenario == "multilingual") listOf("en","ru") else listOf("en")
        val facts = linkedMapOf<String,RankingFacts>()
        val labels = linkedMapOf<String,Label>()
        val candidates = (0 until n).map { i ->
            val t = if (scenario == "repetitive" && i%5 != 0) 0 else random.nextInt(topics.size)
            val quality = random.nextInt(3)
            val relevant = t in preferred
            val grade = if (scenario == "new") quality else if (relevant) 1+quality else if (quality == 2 && t == 4) 1 else 0
            val known = i%4 == 0
            val channel = if (scenario == "repetitive" && t == 0) "repeat" else if (known) "old-$t" else "new-$t-"+(i%37)
            val language = if (scenario == "multilingual" && i%3 == 0) "ru" else if (i%13 == 0) "de" else "en"
            val misleading = scenario == "misleading" && i%3 == 0
            val displayTopic = if (misleading) (t+1)%topics.size else t
            val title = if (scenario == "repetitive" && t == 0) "optics mirror lens setup practical demonstration"
                else if (i%4 == 0) topics[displayTopic]+" introductory explanation chapter "+('a'+i%26)
                else "specialized method "+('a'+displayTopic)+" detail "+('a'+i%26)+" "+('a'+i/26%26)
            val published = if (scenario == "repetitive" && t == 0) now-1 else now-(i%100)*RecommendationModel.DAY
            val item = RecommendationModel.item("v"+i.toString().padStart(4,'0'),channel,title,
                if (i%4 == 0) topics[displayTopic]+" educational context" else "practical detailed explanation",
                language, if (i%3==0) 200 else 600, published)
            // Latent relevance is assigned above, independently of these deliberately noisy scores.
            val baseSignal = if (displayTopic in preferred) 0.62 else 0.23
            val semantic = (baseSignal + random.nextDouble(-0.30,0.30)).coerceIn(0.0,1.0)
            val graph = ((if (relevant) 0.54 else 0.24)+random.nextDouble(-0.35,0.35)).coerceIn(0.0,1.0)
            val cross = i%3 == 0
            val verdicts = preferences.associate { p ->
                p.id to if (i%17 == 0) TopicVerdict.UNCERTAIN else if (p.id == "t$t" || (p.id == "cross" && cross))
                    TopicVerdict.INSIDE else TopicVerdict.OUTSIDE
            }
            val truthAllowed = language in languages && preferences.none { p ->
                val inside = p.id == "t$t" || (p.id == "cross" && cross)
                (p.weight == 0 && inside) || (p.weight == 100 && !inside)
            }
            facts[item.id()] = RankingFacts("1",channel,language,true,verdicts)
            labels[item.id()] = Label(grade,t,truthAllowed)
            val signals = if (historyN == 0) RankingSignals(novelChannel = !known,novelVideo = true)
                else RankingSignals(
                    established = if (i%5 == 0) baseSignal else null,
                    emerging = if (scenario == "shift" && i%2 == 0) graph else null,
                    semantic = if (i%7==0) null else semantic, graph = if(i%5==0) null else graph,
                    engagement = if(known) 0.3 else null, novelChannel = !known, novelVideo = i%8!=0)
            RankingCandidate(RecommendationModel.Candidate(item,
                known || (scenario == "large-subscriptions" && i%3==0), i%8==0, false),
                "1",signals,"t$t","t$t-"+i%4,if(known) "channel" else if(i%2==0) "topic" else "public")
        }
        return Fixture(candidates,facts,labels,preferences,profile,RankingSettings(true,0.55,historyN,20),languages)
    }
    private fun ranked(f: Fixture, pool: List<RankingCandidate>, p: RankingPolicySnapshot, method: String): List<RankingCandidate> {
        if (method.startsWith("D")) {
            val variant = RankingVariant(semantic=method!="D-no-semantic",graph=method!="D-no-graph",
                novelty=method!="D-no-novelty",diversity=method!="D-no-diversity")
            return AdaptiveRanking.emit(AdaptiveRanking.rank(pool,f.profile,p,f.settings,now,variant),p,now)
                .map { it.candidate }
        }
        val eligible = pool.filter { p.eligible(it)!=null }
        val lookup = eligible.associateBy { it.id }
        val adjustment = eligible.associate { c ->
            val manual = 6.4*p.manual(p.eligible(c)!!)
            val semantic = if(method=="A") 0.0 else c.signals.semantic ?: 0.0
            val graph = if(method=="C") c.signals.graph ?: 0.0 else 0.0
            c.id to (manual+0.30*max(semantic,graph))
        }
        return RecommendationModel.select(eligible.map { it.candidate }, f.profile,null,true,
            emptySet(),emptySet(),now,f.settings.exploration,20,emptyMap(),emptyMap(),adjustment)
            .rows().map { lookup.getValue(it.candidate().item().id()) }
    }
    private fun dcg(grades: List<Int>) = grades.mapIndexed { i,g -> (2.0.pow(g)-1)/log2(i+2.0) }.sum()
    private fun fmt(x: Double) = String.format(Locale.ROOT,"%.6f",x)
    private fun usedHeap(): Long = Runtime.getRuntime().let { it.totalMemory()-it.freeMemory() }

    @Test fun comparativeAndScaling() {
        val dir = System.getenv("REC05B_BENCHMARK_DIR")
        assumeTrue(!dir.isNullOrBlank())
        val root = File(dir!!).apply { mkdirs() }
        val quality = File(root,"quality.csv").printWriter()
        val raw = File(root,"predictions.csv").printWriter()
        val perf = File(root,"performance.csv").printWriter()
        quality.println("split,scenario,seed,method,round,precision10,precision20,recall20,ndcg10,ndcg20,relevantNovelVideos,relevantNovelChannels,topics,channels,nearDuplicateRate,repeatedExposureRate,violations,eligibleRecallCeiling")
        raw.println("split,scenario,seed,method,round,position,id,grade,truthEligible,priorExposures,topic,channel")
        perf.println("scenario,pool,interests,phase,sample,latencyMs,heapDeltaBytes")
        try {
            for (split in listOf("development","held-out")) for (scenario in scenarios) for (rep in 0..2) {
                val seed = (if(split=="development") 1000 else 8000)+scenarios.indexOf(scenario)*31+rep
                val f = fixture(seed,scenario,320)
                val p = f.policy()
                val ideal = f.labels.values.filter { it.eligible }.map { it.grade }.sortedDescending()
                val relevantTotal = ideal.count { it>=2 }
                val ceiling = f.candidates.count { p.eligible(it)!=null && f.labels.getValue(it.id).grade>=2 }.toDouble()/max(1,relevantTotal)
                for (method in variants) {
                    val exposures = mutableMapOf<String,Int>()
                    val feedback = mutableMapOf<String,Double>()
                    repeat(5) { round ->
                        val pool = f.candidates.map { c ->
                            c.copy(signals=c.signals.copy(exposures=exposures[c.id]?:0,
                                engagement=max(c.signals.engagement?:0.0,feedback[c.topic]?:0.0)))
                        }
                        val rows = ranked(f,pool,p,method)
                        val grades = rows.map { f.labels.getValue(it.id).grade }
                        val violations = rows.count { !f.labels.getValue(it.id).eligible || p.eligible(it)==null }
                        assertEquals("policy "+scenario+" "+method,0,violations)
                        val novel = rows.filter { f.labels.getValue(it.id).grade>=2 && (exposures[it.id]?:0)==0 }
                        val dup = rows.indices.count { i -> (0 until i).any { j -> AdaptiveRanking.nearDuplicate(rows[i],rows[j]) } }
                        val repeated = rows.count { (exposures[it.id]?:0)>0 }
                        fun ndcg(k: Int): Double = dcg(grades.take(k))/max(1.0,dcg(ideal.take(k)))
                        val metrics = listOf(grades.take(10).count { it>=2 }/10.0,grades.count { it>=2 }/20.0,
                            grades.count { it>=2 }.toDouble()/max(1,relevantTotal),ndcg(10),ndcg(20),
                            novel.count { it.signals.novelVideo }.toDouble(),
                            novel.filter { it.signals.novelChannel }.map { it.channel }.distinct().size.toDouble(),
                            rows.map { f.labels.getValue(it.id).topic }.distinct().size.toDouble(),
                            rows.map { it.channel }.distinct().size.toDouble(),
                            dup.toDouble()/max(1,rows.size),repeated.toDouble()/max(1,rows.size),
                            violations.toDouble(),ceiling)
                        quality.println(listOf(split,scenario,seed,method,round).joinToString(",")+","+metrics.joinToString(","){fmt(it)})
                        rows.forEachIndexed { i,c ->
                            val l=f.labels.getValue(c.id)
                            raw.println(listOf(split,scenario,seed,method,round,i+1,c.id,l.grade,l.eligible,exposures[c.id]?:0,l.topic,c.channel).joinToString(","))
                            exposures[c.id]=(exposures[c.id]?:0)+1
                            // Deterministic simulated opportunity: only selected relevant items at every third position
                            // receive viewing evidence. Unclicked items never become negative.
                            if(i%3==0 && l.grade>=2 && c.topic!=null) {
                                val old=feedback[c.topic]?:0.0
                                feedback[c.topic]=RankingAdaptation.update(old,RankingFeedback(RankingFeedbackKind.WATCH,90_000,85_000,100_000))!!
                            }
                        }
                    }
                }
            }
            for(n in listOf(100,320,1200)) for(scenario in listOf("mature","repetitive")) for(interests in listOf(0,16,56)) {
                val f=fixture(9811,scenario,n,interests)
                val p=f.policy()
                repeat(3) { ranked(f,f.candidates,p,"D") }
                val updated=f.candidates.map { it.copy(signals=it.signals.copy(exposures=1)) }
                for(phase in listOf("initial","incremental")) repeat(5) { sample ->
                    val pool=if(phase=="initial") f.candidates else updated
                    val before=usedHeap()
                    val start=System.nanoTime()
                    val rows=ranked(f,pool,p,"D")
                    val elapsed=(System.nanoTime()-start)/1_000_000.0
                    val delta=usedHeap()-before
                    assertTrue(rows.size<=20)
                    perf.println(listOf(scenario,n,interests,phase,sample,fmt(elapsed),delta).joinToString(","))
                }
            }
        } finally { quality.close();raw.close();perf.close() }
        File(root,"runtime.txt").writeText("JVM="+System.getProperty("java.version")+"\nOS="+System.getProperty("os.name")+
            "\nCPU count="+Runtime.getRuntime().availableProcessors()+"\nHeap delta is noisy used-heap change, not peak or retained memory.\n")
    }
}
