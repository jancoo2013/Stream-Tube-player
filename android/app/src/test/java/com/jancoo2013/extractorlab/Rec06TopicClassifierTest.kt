// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import com.jancoo2013.extractorlab.discovery.semantic.TopicVerdict
import com.jancoo2013.extractorlab.discovery.semantic.SemanticPolicy
import com.jancoo2013.extractorlab.discovery.semantic.SemanticPreference
import org.junit.Assert.*
import org.junit.Test

class Rec06TopicClassifierTest {
    private fun verdict(id: String, title: String, desc: String, lang: String? = "en") =
        Rec06TopicClassifier.classify(ManualTopic(id,id), title, desc, lang)

    @Test fun affirmativeEvidenceMustBeIndependentAndSpanFields() {
        assertEquals(TopicVerdict.INSIDE, verdict("science","Quantum gravity lecture",
            "An introduction to general relativity and the physics of space."))
        assertEquals(TopicVerdict.UNCERTAIN, verdict("science","Quantum gravity lecture",""))
        assertEquals(TopicVerdict.UNCERTAIN, verdict("science","Quantum gravity lecture","Quantum gravity lecture"))
        assertEquals(TopicVerdict.UNCERTAIN, verdict("science","An astonishing discovery","A lecture about space"))
        assertEquals(TopicVerdict.UNCERTAIN, verdict("science","Quantum gravity lecture",
            "An introduction to general relativity",null))
    }

    @Test fun absenceOfKeywordDoesNotCountAsOutside() {
        assertEquals(TopicVerdict.UNCERTAIN, verdict("politics","A morning at home","An interesting afternoon"))
        assertEquals(TopicVerdict.UNCERTAIN, verdict("politics","Bread baking",
            "We learn to prepare a sourdough starter"))
        assertEquals(TopicVerdict.OUTSIDE, verdict("politics","Bread baking",
            "This lesson only covers sourdough starter preparation"))
        assertEquals(TopicVerdict.UNCERTAIN, verdict("politics","Bread baking",
            "This lesson only covers beginner material. We mention a sourdough starter."))
        assertEquals(TopicVerdict.UNCERTAIN, verdict("politics","Bread baking",
            "This lesson only covers sourdough starter preparation. " + "x".repeat(10_001)))
        assertEquals(TopicVerdict.UNCERTAIN, verdict("technology","Bread baking",
            "This lesson only covers sourdough starter preparation"))
        assertEquals(TopicVerdict.UNCERTAIN, verdict("politics","Bread baking",
            "This lesson only covers sourdough starter preparation and a government announcement"))
    }

    @Test fun overlappingTopicsAndNegativeLanguageNeverOverrideExclusion() {
        val t = "Quantum gravity and piano lesson"
        val d = "An introduction to general relativity and music theory"
        val policy = SemanticPolicy(listOf("en"), listOf(
            SemanticPreference("science",100),SemanticPreference("music",0)))
        assertEquals(TopicVerdict.INSIDE, verdict("science",t,d))
        assertEquals(TopicVerdict.INSIDE, verdict("music",t,d))
        assertFalse(policy.permits { verdict(it,t,d) })
        assertEquals(TopicVerdict.UNCERTAIN, verdict("science","Quantum gravity parody",
            "A parody of general relativity"))
        assertEquals(TopicVerdict.UNCERTAIN, verdict("science","Quantum gravity",
            "This is not about general relativity"))
    }

    @Test fun bilingualSupportAndUnsupportedTopicsAbstain() {
        assertEquals(TopicVerdict.INSIDE, verdict("science","Квантовая гравитация",
            "Введение в теорию относительности","ru"))
        assertEquals(TopicVerdict.OUTSIDE, verdict("politics","Выпечка хлеба",
            "Этот урок только о хлебной закваске","ru"))
        assertEquals(TopicVerdict.UNCERTAIN, verdict("politics","Выпечка хлеба",
            "Этот урок только о хлебной закваске","he"))
        assertEquals(TopicVerdict.UNCERTAIN, verdict("law","Judicial review","Constitutional litigation"))
        assertEquals(TopicVerdict.UNCERTAIN,Rec06TopicClassifier.classify(
            ManualTopic("custom-123","Quantum gravity",100,custom=true),"Quantum gravity","General relativity","en"))
        assertEquals(10,Rec06TopicClassifier.supportedTopics().size)
    }

    @Test fun truncatedMetadataCannotProduceEitherHardVerdict() {
        assertEquals(TopicVerdict.UNCERTAIN, verdict("science", "Quantum gravity " + "x".repeat(240),
            "Introduction to general relativity"))
        assertEquals(TopicVerdict.UNCERTAIN, verdict("science", "Quantum gravity",
            "Introduction to general relativity " + "x".repeat(10_001)))
        assertEquals(TopicVerdict.UNCERTAIN, verdict("science", "Quantum gravity",
            "General relativity " + "a ".repeat(2_049)))
        assertEquals(TopicVerdict.UNCERTAIN, verdict("politics", "Bread baking",
            "This lesson only covers sourdough starter " + "a ".repeat(2_049)))
    }

    @Test fun negatedScopeCannotJustifyOutside() {
        assertEquals(TopicVerdict.UNCERTAIN, verdict("politics", "Bread baking",
            "This lesson not only covers sourdough starter preparation"))
        assertEquals(TopicVerdict.UNCERTAIN, verdict("politics", "Bread baking",
            "This lesson no longer only covers sourdough starter preparation"))
        assertEquals(TopicVerdict.UNCERTAIN, verdict("politics", "Выпечка хлеба",
            "Этот урок не только о хлебной закваске", "ru"))
        assertEquals(TopicVerdict.UNCERTAIN, verdict("politics", "Bread baking",
            "This lesson is not solely about sourdough starter preparation"))
    }

    @Test fun evaluationCountsErrorsAndAbstentionsSeparately() {
        val i = TopicVerdict.INSIDE; val o = TopicVerdict.OUTSIDE; val u = TopicVerdict.UNCERTAIN
        val pairs = listOf(i to i, o to o, o to i, i to o, i to u, o to u, u to i, u to u)
        val decisions = pairs.mapIndexed { index, (gold, predicted) ->
            Rec06ClassifierEvaluation.Decision(
                Rec06ClassifierEvaluation.Row("case$index", "science", false, "en", gold, "", "", "synthetic"),
                predicted)
        }
        val c = Rec06ClassifierEvaluation.count(decisions)
        assertEquals(8,c.total)
        assertEquals(6,c.known)
        assertEquals(5,c.decisive)
        assertEquals(4,c.knownDecisive)
        assertEquals(1,c.falseInside)
        assertEquals(1,c.falseOutside)
        assertEquals(1,c.unknownDecisive)
        assertEquals(2,c.knownAbstained)
        assertEquals(1,c.missedInside)
        assertEquals(1,c.missedOutside)
        assertEquals("NA (0/0)",Rec06ClassifierEvaluation.rate(0,0))
        assertTrue(Rec06ClassifierEvaluation.rate(1,2).startsWith("1/2 50.00%"))
        val report = Rec06ClassifierEvaluation.report(decisions)
        assertTrue(report.contains("false_inside=1/2"))
        assertTrue(report.contains("topic/language=science/en"))
        assertTrue(report.contains("decisive_unknown_gold=1"))
    }

    @Test fun evaluationReadsFrozenMetadataAndCallsActualClassifier() {
        val enc = java.util.Base64.getEncoder()
        fun b64(s: String) = enc.encodeToString(s.toByteArray(Charsets.UTF_8))
        val header = Rec06ClassifierEvaluation.HEADER
        val input = listOf("abcdefghijk","science","false","en","INSIDE",
            b64("Quantum gravity"),b64("General relativity\nlecture"),"synthetic-review").joinToString("\t")
        val rows = Rec06ClassifierEvaluation.read(listOf(header,input))
        assertEquals("General relativity\nlecture",rows.single().description)
        assertEquals(TopicVerdict.INSIDE,Rec06ClassifierEvaluation.predict(rows).single().predicted)
        val unknown = input.replace("\ten\t","\t\t")
        assertEquals(TopicVerdict.UNCERTAIN,
            Rec06ClassifierEvaluation.predict(Rec06ClassifierEvaluation.read(listOf(header,unknown))).single().predicted)
        for (bad in listOf(listOf("video_id,metadata_language_hint"), listOf(header),
            listOf(header,input,input), listOf(header,input.substringBeforeLast('\t') + "\t"))) {
            assertTrue("Malformed or provisional data must be rejected",
                runCatching { Rec06ClassifierEvaluation.read(bad) }.isFailure)
        }
    }

    @Test fun longDescriptionsUseCompleteEvidenceForBothAbsoluteDirections() {
        // Synthetic regression witnesses, not a real-video quality estimate.
        val filler = "details ".repeat(180)
        val cases = listOf(
            Triple("en", "Quantum gravity", filler + "General relativity"),
            Triple("ru", "Квантовая гравитация", filler + "Теория относительности"))
        for ((lang, title, desc) in cases) {
            assertTrue(desc.length > 800)
            assertEquals(TopicVerdict.INSIDE, verdict("science",title,desc,lang))
            val exclusive = SemanticPolicy(listOf(lang),listOf(SemanticPreference("science",100)))
            val excluded = SemanticPolicy(listOf(lang),listOf(SemanticPreference("science",0)))
            assertTrue(exclusive.permits { verdict(it,title,desc,lang) })
            assertFalse(excluded.permits { verdict(it,title,desc,lang) })
        }
        val bread = "This lesson only covers sourdough starter. " + filler
        assertEquals(TopicVerdict.OUTSIDE, verdict("politics","Bread baking",bread))
        val excludedPolitics = SemanticPolicy(listOf("en"),listOf(SemanticPreference("politics",0)))
        assertTrue(excludedPolitics.permits { verdict(it,"Bread baking",bread) })
        assertFalse(excludedPolitics.permits { verdict(it,"Bread baking",bread + "government announcement") })
    }

    @Test fun suffixAmbiguityAndConflictingEvidenceCannotBeLost() {
        val filler = "details ".repeat(180)
        val positive = "General relativity. " + filler
        assertEquals(TopicVerdict.UNCERTAIN, verdict("science","Quantum gravity",
            positive + "not about general relativity"))
        val alternative = "This lesson only covers sourdough starter. " + filler
        for (suffix in listOf("not only covers sourdough starter","election campaign","piano lesson")) {
            assertEquals(TopicVerdict.UNCERTAIN, verdict("politics","Bread baking",alternative + suffix))
        }
        assertEquals(TopicVerdict.UNCERTAIN, verdict("science","Квантовая гравитация",
            "Теория относительности. " + filler + "не про физику","ru"))
    }

    @Test fun completeInputAtBudgetIsAllowedButOverflowFailsClosed() {
        val prefix = "General relativity "
        val atCharCap = prefix + "x".repeat(10_000 - prefix.length)
        assertEquals(TopicVerdict.INSIDE, verdict("science","Quantum gravity",atCharCap))
        assertEquals(TopicVerdict.UNCERTAIN, verdict("science","Quantum gravity",atCharCap + "x"))
        val atTokenCap = prefix + "a ".repeat(2_046)
        assertEquals(TopicVerdict.INSIDE, verdict("science","Quantum gravity",atTokenCap))
        assertEquals(TopicVerdict.UNCERTAIN, verdict("science","Quantum gravity",atTokenCap + "a"))
        val tooLong = "This lesson only covers sourdough starter " + "a ".repeat(2_049)
        val exclude = SemanticPolicy(listOf("en"),listOf(SemanticPreference("politics",0)))
        assertFalse(exclude.permits { verdict(it,"Bread baking",tooLong) })
    }


    @Test fun indexedMatcherAgreesWithOriginalLinearScan() {
        fun linear(words: List<String>, pattern: String): Boolean {
            val parts = pattern.split(' ')
            if (words.size < parts.size) return false
            return (0..words.size-parts.size).any { start ->
                parts.indices.all { i ->
                    val term = parts[i]
                    if (term.endsWith("*")) words[start+i].startsWith(term.dropLast(1))
                    else words[start+i] == term
                }
            }
        }
        val random = kotlin.random.Random(60203)
        val vocabulary = listOf("quantum","gravity","general","relativity","not","only",
            "квантовая","квантовых","гравитация","теория","относительности","не","о",
            "bread","baking","starter","a","ai","aircraft","detail","details")
        val patterns = listOf("quantum gravity","general relativity","not only","квантов* гравитац*",
            "теори* относительност*","не о","bread baking","ai","air*","detail*","*",
            "only covers sourdough starter","missing","a a","a *","")
        val samples = mutableListOf(emptyList<String>(), listOf("quantum"),
            listOf("quantum","gravity"), List(2046) { "detail" } + listOf("не","о"))
        repeat(180) {
            samples.add(List(random.nextInt(0, 220)) { vocabulary.random(random) })
        }
        for (words in samples) {
            val index = Rec06PhraseIndex(words)
            for (pattern in patterns) {
                val expected = linear(words,pattern)
                assertEquals("pattern=" + pattern,expected,index.has(pattern))
                assertEquals("cached pattern=" + pattern,expected,index.has(pattern))
            }
        }
    }

    @Test fun recommendationLanguageUsesOnlyTitleAndPreservesUnknown() {
        assertEquals("ru",ContentLanguages.recommendationTitle("Квантовая гравитация"))
        assertEquals("en",ContentLanguages.recommendationTitle("The science of gravity"))
        assertEquals("he",ContentLanguages.recommendationTitle("שלום עולם"))
        assertEquals("uk",ContentLanguages.recommendationTitle("Українська історія"))
        assertNull(ContentLanguages.recommendationTitle("12345"))
        assertNull(ContentLanguages.recommendationTitle("CNC 2026"))
        assertNull(ContentLanguages.recommendationTitle(null))
        assertNull(ContentLanguages.recommendationTitle("   "))
        // Legacy explicit language handling remains available outside the new path.
        assertEquals("en",ContentLanguages.infer("Квантовая гравитация","en"))
        assertEquals("ru",ContentLanguages.recommendationTitle("Квантовая гравитация"))
    }

    @Test fun titleLanguagesHonorOrderedPreferencesAndStrictUnknownPolicy() {
        val languages = listOf("ru","en")
        val policy = LearningPolicy(true,true,.2,1,languages = languages)
        val semantic = SemanticPolicy(languages)
        val ru = ContentLanguages.recommendationTitle("Научная лекция")
        val en = ContentLanguages.recommendationTitle("The science lecture")
        assertTrue(semantic.languageAllowed(ru))
        assertTrue(semantic.languageAllowed(en))
        assertFalse(semantic.languageAllowed(ContentLanguages.recommendationTitle("שלום עולם")))
        assertFalse(semantic.languageAllowed(ContentLanguages.recommendationTitle("12345")))
        assertTrue(SemanticPolicy(emptyList()).languageAllowed(null))
        assertTrue(ContentLanguages.priority(ru,policy) > ContentLanguages.priority(en,policy))
        val reverse = policy.copy(languages = languages.reversed())
        assertTrue(ContentLanguages.priority(en,reverse) > ContentLanguages.priority(ru,reverse))
    }

    @Test fun absoluteSlidersDoNotBlockLanguageAdmissionOrRefresh() {
        val p = LearningPolicy(true,true,.2,1,languages=listOf("ru","en"),engine2=true)
        for(weight in 0..100 step 5) {
            val scope = p.copy(manualTopics=listOf(ManualTopic("science","Science",weight)))
            for(lang in listOf("ru","en","he",null)) {
                assertEquals(lang in p.languages,scope.admitsRecommendationLanguage(lang))
                assertTrue(scope.copy(languages=emptyList()).admitsRecommendationLanguage(lang))
            }
            assertTrue(recommendationScopeCurrent(scope,scope,7,7))
        }
        val joint = p.copy(manualTopics=listOf(ManualTopic("science","Science",100),ManualTopic("music","Music",0)))
        assertTrue(joint.admitsRecommendationLanguage("ru"))
        assertFalse(joint.copy(unknownLanguage=true).admitsRecommendationLanguage(null))
        assertTrue(joint.copy(engine2=false).admitsRecommendationLanguage("ru"))
    }

    @Test fun inspectedPlainMetadataPreservesFullTextAndVideoIdentity() {
        val id = "abcdefghijk"
        val title = "Quantum gravity"
        val description = "details ".repeat(180) + "general relativity"
        val evidence = requireNotNull(Rec06FullMetadata.capture(id,id,title,description,true))
        assertEquals(id,evidence.videoId())
        assertEquals(title,evidence.title())
        assertEquals(description,evidence.description())
        assertEquals(TopicVerdict.INSIDE,verdict("science",evidence.title(),evidence.description()))
        val contradiction = requireNotNull(Rec06FullMetadata.capture(id,id,title,
            description + " not about general relativity",true))
        assertEquals(TopicVerdict.UNCERTAIN,verdict("science",contradiction.title(),contradiction.description()))
        assertNull(Rec06FullMetadata.capture(id,"abcdefghijx",title,description,true))
        assertNull(Rec06FullMetadata.capture("invalid","invalid",title,description,true))
        assertNull(Rec06FullMetadata.capture(id,id,title,description,false))
        assertNull(Rec06FullMetadata.capture(id,id,title,null,true))
        assertNull(Rec06FullMetadata.capture(id,id,title," ",true))
        assertNull(Rec06FullMetadata.capture(id,id," ",description,true))
        assertNull(Rec06FullMetadata.capture(id,id,"x".repeat(241),description,true))
        assertNull(Rec06FullMetadata.capture(id,id,title,"x".repeat(10_001),true))
        assertNotNull(Rec06FullMetadata.capture(id,id,"x".repeat(240),"x".repeat(10_000),true))
    }

    @Test fun shadowClassifierCountsMissingEvidenceAndJointAbsoluteRules() {
        val topics = listOf(ManualTopic("science","Science",100),ManualTopic("music","Music",0))
        val candidates = listOf(
            Rec06AuditCandidate("abcdefghijk","Quantum gravity","en"),
            Rec06AuditCandidate("abcdefghijx","Quantum gravity","en"),
            Rec06AuditCandidate("abcdefghijy","Quantum gravity","en"))
        val a = candidates[0]
        val b = candidates[1]
        val report = requireNotNull(Rec06ShadowClassifier.audit(candidates,topics) {
            when (it.id) {
                a.id -> Rec06FullMetadata.capture(a.id,a.id,a.title,
                    "This lesson only covers general relativity",true)
                b.id -> Rec06FullMetadata.capture(b.id,b.id,b.title,
                    "General relativity and music theory",true)
                else -> null
            }
        })
        assertEquals(3,report.sampled)
        assertEquals(2,report.completeMetadata)
        assertEquals(2,report.inside)
        assertEquals(1,report.outside)
        assertEquals(3,report.uncertain)
        assertEquals(1,report.hypotheticalPass)
    }

    @Test fun shadowClassifierBoundsWorkAndRejectsMismatchedEvidence() {
        val topic = ManualTopic("science","Science",100)
        val pool = List(40) { Rec06AuditCandidate(it.toString().padStart(11,'0'),"Quantum gravity","en") }
        var calls = 0
        val report = requireNotNull(Rec06ShadowClassifier.audit(pool, listOf(topic)) {
            calls++
            Rec06FullMetadata.capture("abcdefghijk","abcdefghijk","Quantum gravity","General relativity",true)
        })
        assertEquals(40,report.eligiblePool)
        assertEquals(32,calls)
        assertEquals(32,report.uncertain)
        assertEquals(0,report.completeMetadata)
        assertEquals(0,report.hypotheticalPass)
        val tooMany = List(9) { ManualTopic("custom-$it","Custom",0,custom=true) }
        assertTrue(requireNotNull(Rec06ShadowClassifier.audit(pool,tooMany) {
            error("No work allowed beyond topic budget")
        }).skippedTopicBudget)
        assertNull(Rec06ShadowClassifier.audit(pool,listOf(topic.copy(weight=50))) {
            error("No diagnostic without absolute rules")
        })
    }

    @Test fun experimentalRefreshScopeRejectsPolicyAndRevisionChanges() {
        val p = LearningPolicy(true,true,.2,1,languages=listOf("en"),engine2=true)
        assertTrue(recommendationScopeCurrent(p,p,7,7))
        assertFalse(recommendationScopeCurrent(p,p,7,8))
        assertFalse(recommendationScopeCurrent(p,p.copy(languages=listOf("ru")),7,7))
        assertFalse(recommendationScopeCurrent(p,p.copy(epoch=2),7,7))
        assertFalse(recommendationScopeCurrent(p,p.copy(engine2=false),7,7))
        assertFalse(recommendationScopeCurrent(p.copy(engine2=false),p,7,7))
        val strict = p.copy(manualTopics=listOf(ManualTopic("science","Science",100)))
        assertTrue(recommendationScopeCurrent(strict,strict,7,7))
        val legacy = p.copy(engine2=false)
        assertTrue(recommendationScopeCurrent(legacy,legacy,7,8))
    }

    @Test fun recommendationStampRejectsStaleUiAndQueueSelections() {
        val p = LearningPolicy(true,true,.2,1,languages=listOf("en"),engine2=true)
        val stamp = RecommendationStamp(p,17)
        assertTrue(stamp.current(p,17))
        assertFalse(stamp.current(null,17))
        assertFalse(stamp.current(p,18))
        assertFalse(stamp.current(p.copy(languages=listOf("ru")),17))
        assertFalse(stamp.current(p.copy(engine2=false),17))
        assertFalse(stamp.current(p.copy(manualTopics=listOf(ManualTopic("music","Music",0))),17))
        val legacy = p.copy(engine2=false)
        assertTrue(RecommendationStamp(legacy,17).current(legacy,18))
        assertFalse(RecommendationStamp(legacy,17).current(p,17))
        assertFalse(RecommendationStamp(legacy,17).current(legacy.copy(epoch=2),17))
        assertTrue(RecommendationStamp(p.copy(manualTopics=listOf(ManualTopic("music","Music",0))),17)
            .current(p.copy(manualTopics=listOf(ManualTopic("music","Music",0))),17))
    }

    @Test fun sharedSemanticVideoParsingMatchesIndividualScoresAndPolicyVetoes() {
        val index = com.jancoo2013.extractorlab.discovery.semantic.SemanticEvidence()
        val domain = SemanticFixtures.development.first()
        domain.observations().forEach { index.recordAdmitted(it,"en") }
        val matcher = com.jancoo2013.extractorlab.discovery.semantic.SemanticRelevance(index)
        val interests = listOf(domain.seed,domain.narrower,domain.related,domain.secondary,
            domain.contextA,domain.contextB,domain.bridge,domain.unrelated).map { SemanticFixtures.interest(it) }
        val videos = SemanticFixtures.development.flatMap { it.videos() }.map { it.text() } +
            listOf(com.jancoo2013.extractorlab.discovery.semantic.PublicVideoText("Квантовая гравитация",
                "Теория относительности","Физика","ru"),
                com.jancoo2013.extractorlab.discovery.semantic.PublicVideoText("",language=null))
        val policies = listOf(SemanticPolicy(emptyList()),SemanticPolicy(listOf("en")),
            SemanticPolicy(listOf("ru")),SemanticPolicy(emptyList(),listOf(
                com.jancoo2013.extractorlab.discovery.semantic.SemanticPreference("science",100))),
            SemanticPolicy(emptyList(),listOf(
                com.jancoo2013.extractorlab.discovery.semantic.SemanticPreference("science",80))))
        for (video in videos) for (policy in policies) for (allowed in listOf(true,false)) {
            for (decision in TopicVerdict.entries) {
                val expected = interests.map { matcher.evaluate(video,it,policy,allowed) { decision } }
                assertEquals(expected,matcher.evaluateAll(video,interests,policy,allowed) { decision })
            }
        }
        assertTrue(matcher.evaluateAll(videos.first(),emptyList(),policies.first(),true).isEmpty())
        assertTrue(matcher.evaluateAll(videos.first(),interests,policies.first(),true).any { it?.relevant == true })
    }

    private data class Example(val topic: String,val title: String,val description: String,
                               val lang: String,val label: TopicVerdict)
    // Human-authored synthetic scenarios, not a statistical sample of real videos.
    // The label is about the intended subject of the text; an abstention is permitted.
    @Test fun syntheticChallengeSetMeasuresDirectionalErrorsSeparatelyFromCoverage() {
        val inside = TopicVerdict.INSIDE
        val outside = TopicVerdict.OUTSIDE
        val unknown = TopicVerdict.UNCERTAIN
        val examples = listOf(
            Example("science","Black hole observations","General relativity explains these observations","en",inside),
            Example("music","Guitar chords for beginners","A piano lesson on harmony follows","en",inside),
            Example("crafts","Metal cutting demonstration","CNC machining and tools","en",inside),
            Example("economics","Bond yield basics","How monetary policy changes bond prices","en",inside),
            Example("chess","Шахматные дебюты","Сицилианская защита на примерах","ru",inside),
            Example("aviation","Jet engine overhaul","Aircraft maintenance in a hangar","en",inside),
            Example("technology","Machine learning tutorial","Building a neural network","en",inside),
            Example("gardening","Tomato seedlings","Greenhouse growing in spring","en",inside),
            Example("politics","Парламентские выборы","Обсуждение правительственной коалиции","ru",inside),
            Example("cooking","Рецепт пирога","Приготовление блюда к ужину","ru",inside),
            Example("science","Bread baking lesson","This demonstration only covers sourdough starter preparation","en",outside),
            Example("chess","Monetary policy briefing","This lecture is solely about inflation rate measurement","en",outside),
            Example("aviation","Cake baking","This class is solely about a pasta recipe","en",outside),
            Example("music","Фрезерный станок","Урок посвящен исключительно токарной обработке","ru",outside),
            Example("politics","Tomato seedlings","This video only covers greenhouse growing","en",outside),
            Example("science","Piano lesson","We practice the instrument and music theory","en",outside),
            Example("science","Quantum gravity","Quantum gravity","en",inside),
            Example("politics","Bread baking","An interview on bread baking and elections","en",inside),
            Example("science","A story about space","A personal account","en",unknown),
            Example("science","Quantum gravity metaphor","A metaphor borrowed from general relativity","en",unknown),
            Example("politics","Bread baking","This video only covers sourdough starter and government coalition talks","en",inside),
            Example("technology","Jet engine maintenance","This film only covers aircraft maintenance","en",unknown),
            Example("cooking","Bread baking and election campaign","Cooking recipe and foreign policy analysis","en",inside),
            Example("law","An appeal court ruling","Constitutional law and legal interpretation","en",inside),
            Example("music","Baking a cake","A recipe for a birthday party","en",outside),
            Example("science","Черная дыра","Метафора теории относительности","ru",unknown)
        )
        val results = examples.map { it to verdict(it.topic,it.title,it.description,it.lang) }
        val decisive = results.filter { it.second != unknown }
        val falseInsides = decisive.count { it.second == inside && it.first.label != inside }
        val falseOutsides = decisive.count { it.second == outside && it.first.label != outside }
        assertEquals("False inclusion on challenge set",0,falseInsides)
        assertEquals("False exclusion on challenge set",0,falseOutsides)
        assertTrue("Classifier must not pass by always abstaining",decisive.size >= 14)
        assertTrue("Ambiguous cases must remain unresolved",results.count { it.second == unknown } >= 6)
        println("REC06B synthetic challenge n=${examples.size} decisive=${decisive.size} abstained=${examples.size-decisive.size} falseInside=$falseInsides falseOutside=$falseOutsides")
    }
}
