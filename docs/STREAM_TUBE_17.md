# Stream Tube 1.7

**Build 40 · Recommendation Engine 3.0**

## Русский

- **Лента и поиск новых видео.** Главная автоматически подгружает следующую порцию при прокрутке. Обновлённый подбор расширяет круг источников и тем. Кнопка «Обновить» учитывает недавно показанные карточки и ищет новые варианты, когда локального каталога недостаточно.
- **Интересы и адаптация.** Веса интересов влияют на вероятность появления темы. Значимый просмотр может сразу повлиять на рекомендации текущего сеанса. Вклад просмотра зависит от фактически просмотренной части и длительности ролика. Превью, случайные открытия и перемотки сами по себе не считаются полноценными просмотрами.
- **Обратная связь и разнообразие.** «Не интересует» скрывает ролик и снижает вероятность показа похожих видео. «Не показывать канал» исключает канал. Движок учитывает только карточки, которые достаточно долго были видны на экране, и ограничивает чрезмерную концентрацию показов по каналам и темам.
- **Повторные рекомендации.** Ранее просмотренные видео появляются реже. Для повторной рекомендации нужно как минимум два осмысленных просмотра.
- **Dynamic Ambient.** В светлой и тёмной темах карточки получают мягкий цветовой акцент от превью, а выделение активной вкладки следует выбранному цвету интерфейса.
- **Стабильность.** Очистка истории также сбрасывает связанные с ней сигналы показов, а задержанные события воспроизведения не восстанавливают удалённую историю. Настройки рекомендаций сохраняются.

На Galaxy A55 эту версию ещё предстоит проверить.

## English

- **Feed and discovery.** The Home feed loads more recommendations as you scroll. Updated discovery draws from a wider range of sources and topics. Refresh accounts for recently shown cards and looks for new options when the local catalog runs short.
- **Interests and adaptation.** Interest weights influence how often topics appear. A meaningful view can affect recommendations in the current session. A view's contribution reflects how much of the video was actually watched and how long it is. Previews, accidental opens, and seeks alone do not count as meaningful views.
- **Feedback and variety.** “Not interested” hides the video and reduces the chance of seeing similar content. “Don't show this channel” excludes the channel. The engine counts impressions only after a card has been visible long enough and limits excessive exposure to the same channels and topics.
- **Repeat recommendations.** Previously watched videos appear less often. A video becomes eligible for repeat recommendation after at least two meaningful views.
- **Dynamic Ambient.** In light and dark themes, cards get a subtle tint from their thumbnails and the active navigation tab follows the chosen accent color.
- **Stability.** Clearing history also resets its associated impression signals. Delayed playback events no longer restore cleared history, and recommendation settings are preserved.

Galaxy A55 validation is pending.
