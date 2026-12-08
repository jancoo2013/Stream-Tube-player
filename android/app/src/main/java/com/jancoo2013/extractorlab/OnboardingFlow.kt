// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

/**
 * Presentation-only content for the optional Stream Tube tour.
 *
 * C04 owns when this tour is shown and whether a completed or skipped run is
 * recorded. Do not read or write installation state from this file.
 */
internal data class OnboardingStage(
    val title: String,
    val introduction: String,
    val details: List<String>
)

internal object OnboardingGuide {
    val stages: List<OnboardingStage> = listOf(
        OnboardingStage(
            "Знакомство со Stream Tube",
            "Находи и смотри видео YouTube без рекламы и входа в аккаунт Google.",
            listOf(
                "Если ты раньше пользовался YouTube, можешь перенести свои предпочтения через настройки приложения.",
                "История просмотров, избранное и настройки сохраняются на твоём устройстве.",
                "К основным функциям можно вернуться из нижней панели приложения."
            )
        ),
        OnboardingStage(
            "Поиск видео и каналов",
            "Введи название видео, имя канала или ключевые слова и нажми поиск.",
            listOf(
                "Если ищешь канал, его карточка показывается над результатами видео.",
                "Дополнительно можно вставить ссылку YouTube, чтобы открыть конкретное видео напрямую."
            )
        ),
        OnboardingStage(
            "Мои интересы",
            "Приложение изучает твои предпочтения и постепенно подбирает подходящие видео. При первом запуске без импорта профиль интересов пуст.",
            listOf(
                "Управляй темами вручную: Главная → Мои интересы.",
                "0% — исключить тему, 50% — обычный приоритет, 100% — только выбранная тема (по доступным метаданным).",
                "Для обучения учитываются просмотры и поиски, но не перемотанные минуты.",
                "Перенос предпочтений: Настройки → Импорт из YouTube → Импортировать предпочтения из YouTube. Сохраняются только обобщённые интересы, а не история YouTube."
            )
        ),
        OnboardingStage(
            "Языки и проигрыватель",
            "Выбирай предпочтительные языки и управляй воспроизведением.",
            listOf(
                "В разделе «Языки» задай порядок предпочтений, например: русский, затем английский.",
                "В проигрывателе доступны скорость, качество, субтитры и поддерживаемые аудиодорожки.",
                "Доступность переводов названий, субтитров и звуковых дорожек зависит от видео."
            )
        ),
        OnboardingStage(
            "Библиотека и настройки",
            "Сохраняй интересные видео и возвращайся к просмотру.",
            listOf(
                "В библиотеке доступны история, избранное и «Смотреть позже».",
                "Подписывайся на каналы локально, без авторизации Google.",
                "В «Настройках» выбери параметры воспроизведения и персонализации и нажми «Сохранить»."
            )
        )
    )
}

internal enum class OnboardingExit { COMPLETED, SKIPPED }

/** Pure navigation model; safe to test without Android and without persisted state. */
internal data class OnboardingProgress(
    val index: Int = 0,
    val outcome: OnboardingExit? = null
) {
    init {
        require(index in OnboardingGuide.stages.indices) { "Unknown onboarding step" }
    }

    val isLast: Boolean get() = index == OnboardingGuide.stages.lastIndex

    fun next(): OnboardingProgress = when {
        outcome != null -> this
        isLast -> copy(outcome = OnboardingExit.COMPLETED)
        else -> copy(index = index + 1)
    }

    fun back(): OnboardingProgress = when {
        outcome != null -> this
        index == 0 -> copy(outcome = OnboardingExit.SKIPPED)
        else -> copy(index = index - 1)
    }

    fun skip(): OnboardingProgress =
        if (outcome != null) this else copy(outcome = OnboardingExit.SKIPPED)
}
