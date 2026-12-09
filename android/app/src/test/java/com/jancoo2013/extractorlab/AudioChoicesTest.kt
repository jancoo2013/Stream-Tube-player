package com.jancoo2013.extractorlab

import org.junit.Assert.*
import org.junit.Test

class AudioChoicesTest {
    private fun candidate(key: String, language: String, type: String, quality: String = "720p") =
        LabProvider.Candidate("$quality · MP4 + AAC", "video", "audio-$key", key, language, "", type)
    private val en = candidate("en", "en", "ORIGINAL")
    private val ru = candidate("ru", "ru", "DUBBED")
    private val ru1080 = candidate("ru", "ru", "DUBBED", "1080p")
    private val descriptive = candidate("desc", "ru", "DESCRIPTIVE")

    @Test fun preferenceBeatsOriginalAndQuality() {
        val choices = listOf(en, ru1080, ru, descriptive)
        assertEquals(ru, AudioChoices.initial(choices, listOf("ru","en"),720))
        assertEquals(en, AudioChoices.initial(choices,listOf("en","ru"),1080))
        assertEquals(en, AudioChoices.initial(choices,listOf("he"),1080))
        assertEquals(ru1080, AudioChoices.quality(choices,"ru",1080))
    }
    @Test fun recoveryDoesNotChangeLanguage() {
        assertNull(AudioChoices.recover(listOf(en),ru))
        assertEquals(ru1080, AudioChoices.recover(listOf(en,ru1080),ru))
        assertEquals(ru.copyForTest("ru-new"), AudioChoices.recover(listOf(en,ru.copyForTest("ru-new")),ru))
    }
    @Test fun recoveryRejectsReusedKeyForDifferentAudioType() {
        val reusedKey = candidate("ru", "ru", "DESCRIPTIVE")
        val replacement = ru.copyForTest("replacement")
        assertNull(AudioChoices.recover(listOf(reusedKey), ru))
        assertEquals(replacement, AudioChoices.recover(listOf(reusedKey, replacement), ru))
    }
    private fun LabProvider.Candidate.copyForTest(key: String) =
        candidate(key,audioLanguage(),audioType())
    @Test fun realLanguageEvidenceOverridesTitleAndUsesPriority() {
        val policy = LearningPolicy(true,true,.2,0,listOf("ru","en"))
        assertEquals("en", AudioChoices.best(AudioChoices.evidence(listOf(en,descriptive)),policy))
        assertEquals("ru", AudioChoices.best(AudioChoices.evidence(listOf(en,ru)),policy))
        assertNull(AudioChoices.evidence(listOf(LabProvider.Candidate("360p","video",null))))
        assertEquals("ru", ContentLanguages.infer("Русский заголовок",null))
        val englishOnly = LearningPolicy(true,true,.2,0,listOf("en"))
        assertEquals("ru", AudioChoices.recommendationLanguage("The English title", "audio:ru", englishOnly))
        assertEquals("en", AudioChoices.recommendationLanguage("Русский заголовок", "audio:ru,en", englishOnly))
        assertEquals("en", AudioChoices.recommendationLanguage("The English title", "audio:und,mul,zxx", englishOnly))
        assertNull(AudioChoices.recommendationLanguage("12345", null, englishOnly))
        assertEquals("he", AudioChoices.best("audio:iw-IL", LearningPolicy(true,true,.2,0,listOf("he"))))
    }
}
