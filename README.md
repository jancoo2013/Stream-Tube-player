# Stream Tube Player

Независимый Android-плеер для YouTube с локальной библиотекой и персональными рекомендациями.

An independent Android player for YouTube with an on-device library and personalized recommendations.

## Возможности / Features

- Воспроизведение без входа в Google-аккаунт / Playback without Google account sign-in.
- История, избранное, «Смотреть позже» и локальные подписки / History, favorites, watch later and local subscriptions.
- Локальные персональные рекомендации и импорт Google Takeout / On-device recommendations and Google Takeout import.
- Бесконечная главная лента, ручное обновление и возврат наверх / Infinite Home feed, manual refresh and scroll to top.
- Компактные карточки, светлая и тёмная темы Dynamic Ambient, явное закрытие поиска / Compact cards, light and dark Dynamic Ambient themes and explicit search dismissal.
- Автоматический и ручной выбор качества, аудиодорожек и скорости / Automatic and manual quality, audio track and playback speed selection.
- Фоновое воспроизведение, PiP и субтитры / Background playback, picture-in-picture and subtitles.

[Stream Tube 1.7.2 (build 42) / Что нового](docs/STREAM_TUBE_172.md) · [1.7.1](docs/STREAM_TUBE_171.md)

## Android

- Android 13+ (API 33).
- ARM64 (`arm64-v8a`).

## Скачать / Download

The owner receives the permanently signed APK through the private release handoff. The Releases page lists any APKs made available publicly.

Владелец получает APK с постоянной подписью через приватный релизный процесс. Публично доступные APK указаны на странице Releases.

[Releases / Релизы](https://github.com/jancoo2013/Stream-Tube-player/releases)

## Project status / Статус

Active development concludes with 1.7.2. Playback and feed availability depend on the device, connection and YouTube. Long-term recommendation adaptation and final Galaxy A55 acceptance remain unverified. This independent project has no affiliation with YouTube or Google.

Активная разработка завершается выпуском 1.7.2. Воспроизведение и доступность ленты зависят от устройства, соединения и YouTube. Долгосрочная адаптация рекомендаций и итоговая приёмка на Galaxy A55 ещё не подтверждены. Проект не связан с YouTube или Google.

## Source and third-party components

The application uses NewPipe Extractor and incorporates material from Stream Tube Desktop. The unsigned build handoff contains corresponding source, third-party notices and checksums.

- [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor)
- [Stream Tube Desktop](https://github.com/Avaneesh-Inamdar/Stream-Tube-Desktop)

## Source and build verification / Исходники и сборка

This repository holds the public source snapshot for Stream Tube 1.7.2 (build 42). After reviewing the exact source commit on `main`, the repository owner runs **Stream Tube unsigned verification** manually. Select `upload_unsigned` to retain the unsigned APK and verification files as an Actions artifact. The existing private handoff verifies and signs that exact APK with the permanent certificate.

Здесь размещён снимок исходников версии 1.7.2 (build 42). После проверки точного коммита в `main` владелец вручную запускает **Stream Tube unsigned verification** с параметром `upload_unsigned`. Workflow выполняет тесты, проверки зависимостей и безопасности и собирает неподписанный APK. Приватная процедура проверяет и подписывает именно этот файл постоянным сертификатом.

For maintenance, start from the source commit associated with the signed build. Preserve the application ID and existing migrations. Use a higher build number and the same certificate for any future in-place update. If build verification or signing fails, keep the last working APK and data in place and resume from the corresponding verified source and artifact.

[Installation and integrity verification / Установка и проверка](INSTALL.md)

## Licensing / Лицензирование

Project-owned source is distributed under GPL-3.0-or-later; third-party material retains its original licensing and copyright notices. See [GNU GPL v3](LICENSE), [Stream Tube Desktop MIT notice and attribution](third_party/stream-tube/README.md), and [NewPipeExtractor GPL v3 notice](android/extractor-lab/src/main/assets/licenses/NewPipeExtractor-GPL-3.0.txt). The corresponding source for each distributed APK and required third-party notices must accompany its release.

