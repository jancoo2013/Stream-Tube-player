# Stream Tube Player

Независимый Android-плеер для YouTube с локальной библиотекой и персональными рекомендациями.

An independent Android player for YouTube with an on-device library and personalized recommendations.

## Возможности / Features

- Воспроизведение без входа в Google-аккаунт / Playback without Google account sign-in.
- История, избранное, «Смотреть позже» и локальные подписки / History, favorites, watch later and local subscriptions.
- Локальные персональные рекомендации и импорт Google Takeout / On-device recommendations and Google Takeout import.
- Автоматический и ручной выбор качества, аудиодорожек и скорости / Automatic and manual quality, audio track and playback speed selection.
- Фоновое воспроизведение, PiP и субтитры / Background playback, picture-in-picture and subtitles.

[Release notes 1.7.1 / Что нового](docs/STREAM_TUBE_171.md)

## Android

- Android 13+ (API 33).
- ARM64 (`arm64-v8a`).

## Скачать / Download

Stream Tube 1.7.1 is being prepared for signed release. No public APK is available in this repository yet.

Stream Tube 1.7.1 готовится к выпуску с постоянной подписью. APK в этом репозитории пока недоступен.

[Releases / Релизы](https://github.com/jancoo2013/Stream-Tube-player/releases)

## Project status / Статус

Beta software. Playback and network performance can vary by device and connection. This is an independent project and is not affiliated with YouTube or Google.

Бета-версия: работа приложения зависит от устройства и качества соединения. Проект не связан с YouTube или Google.

## Source and third-party components

The application uses NewPipe Extractor and incorporates material from Stream Tube Desktop. Corresponding source, third-party license notices and checksums are to accompany the public release. The public release package is pending review.

- [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor)
- [Stream Tube Desktop](https://github.com/Avaneesh-Inamdar/Stream-Tube-Desktop)

## Source and build verification / Исходники и сборка

This repository contains the reviewed clean source snapshot of Stream Tube 1.7.1 (build 41). Use the **Stream Tube unsigned verification** workflow on the default branch to run tests, dependency and security checks and compile the unsigned APK. The workflow is manual only. Selecting `upload_unsigned` makes its unsigned build and verification files available as an Actions artifact. Permanent signing and final APK publication are separate from public CI.

Здесь размещён проверенный снимок исходников версии 1.7.1 (build 41). Workflow **Stream Tube unsigned verification** запускается вручную и выполняет тесты, проверки зависимостей и безопасности, сборку неподписанного APK. Ключ постоянной подписи не хранится в публичном репозитории.

[Installation and integrity verification / Установка и проверка](INSTALL.md)

## Licensing / Лицензирование

Project-owned source is distributed under GPL-3.0-or-later; third-party material retains its original licensing and copyright notices. See [GNU GPL v3](LICENSE), [Stream Tube Desktop MIT notice and attribution](third_party/stream-tube/README.md), and [NewPipeExtractor GPL v3 notice](android/extractor-lab/src/main/assets/licenses/NewPipeExtractor-GPL-3.0.txt). The corresponding source for each distributed APK and required third-party notices must accompany its release.

