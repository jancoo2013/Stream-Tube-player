// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import org.junit.Assert.*
import org.junit.Test

class OnboardingFlowTest {
    @Test fun startsAtFirstStepWithoutOutcome() {
        val state = OnboardingProgress()
        assertEquals(0, state.index)
        assertNull(state.outcome)
        assertFalse(state.isLast)
        assertTrue(OnboardingGuide.stages.size >= 4)
    }

    @Test fun nextTraversesEveryStepBeforeCompleting() {
        var state = OnboardingProgress()
        for (index in 1 until OnboardingGuide.stages.size) {
            state = state.next()
            assertEquals(index, state.index)
            assertNull(state.outcome)
        }
        assertTrue(state.isLast)
        val finished = state.next()
        assertEquals(OnboardingExit.COMPLETED, finished.outcome)
        assertEquals(OnboardingGuide.stages.lastIndex, finished.index)
        assertEquals(finished, finished.next())
    }

    @Test fun backReturnsToPreviousStep() {
        val state = OnboardingProgress().next().next()
        assertEquals(2, state.index)
        assertEquals(1, state.back().index)
        assertEquals(0, state.back().back().index)
        assertNull(state.back().back().outcome)
    }

    @Test fun androidBackFromFirstStepSkipsTour() {
        val skipped = OnboardingProgress().back()
        assertEquals(OnboardingExit.SKIPPED, skipped.outcome)
        assertEquals(0, skipped.index)
    }

    @Test fun skipWorksFromEveryStep() {
        for (index in OnboardingGuide.stages.indices) {
            val skipped = OnboardingProgress(index).skip()
            assertEquals(index, skipped.index)
            assertEquals(OnboardingExit.SKIPPED, skipped.outcome)
        }
    }

    @Test fun exitedTourIsTerminalAndCannotFireAnotherOutcome() {
        val completed = OnboardingProgress(OnboardingGuide.stages.lastIndex).next()
        assertEquals(completed, completed.next())
        assertEquals(completed, completed.back())
        assertEquals(completed, completed.skip())
        val skipped = OnboardingProgress().skip()
        assertEquals(skipped, skipped.next())
        assertEquals(skipped, skipped.back())
        assertEquals(skipped, skipped.skip())
    }

    @Test fun rejectsOutOfRangeStepIndices() {
        assertThrows(IllegalArgumentException::class.java) { OnboardingProgress(-1) }
        assertThrows(IllegalArgumentException::class.java) { OnboardingProgress(OnboardingGuide.stages.size) }
    }

    @Test fun importIsExplainedInTheTourWithTheActualSettingsPath() {
        val stages = OnboardingGuide.stages
        assertTrue(stages.first().details.any { it.contains("предпочтения") && it.contains("настройки") })
        assertTrue(stages[2].details.any { it.contains("Главная → Мои интересы") })
        assertTrue(stages[2].details.any {
            it.contains("Настройки → Импорт из YouTube → Импортировать предпочтения из YouTube")
        })
    }

    @Test fun takeoutLinkSelectsOnlyYoutubeProduct() {
        assertEquals("https://takeout.google.com/settings/takeout/custom/youtube", TAKEOUT_URL)
    }

    @Test fun everyStepHasReadableUniqueContent() {
        val stages = OnboardingGuide.stages
        assertEquals(stages.size, stages.map { it.title }.toSet().size)
        assertTrue(stages.all { stage ->
            stage.title.isNotBlank() && stage.introduction.isNotBlank() &&
                stage.details.isNotEmpty() && stage.details.all(String::isNotBlank)
        })
    }
}
