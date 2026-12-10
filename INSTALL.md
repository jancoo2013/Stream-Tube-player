# Installation and release verification / Установка и проверка релиза

## Requirements / Требования

Android 13 or newer, ARM64 (`arm64-v8a`).

## Installation / Установка

1. Open this repository's [Releases](https://github.com/jancoo2013/Stream-Tube-player/releases) page.
2. Once a public release is available, download its `StreamTube.apk` asset (not the source archive).
3. Open the APK and follow Android's installation instructions. If needed, allow installation from the application used to open the APK.

Для установки открой страницу [Releases](https://github.com/jancoo2013/Stream-Tube-player/releases). После публикации скачай файл `StreamTube.apk` и открой его. При необходимости разреши установку из этого источника в настройках Android.

Install updates over the existing application to retain its local data. If Android reports a signing certificate mismatch, do not uninstall the existing application just to bypass the error: uninstalling may erase your local library.

Устанавливай обновления поверх предыдущей версии. При несовпадении сертификата не удаляй старое приложение ради обхода ошибки: это может привести к потере локальной библиотеки.

## Release preparation / Подготовка релиза

- Stream Tube 1.7.2 (build 42) upgrades build 41 in place when signed with the permanent certificate. Final verification of this upgrade on Galaxy A55 is pending.
- Use the SHA-256 in the signed build's `SHA256SUMS.txt`. The owner receives the archive through the private handoff. Public availability is confirmed by the Releases page and its assets.

### APK verification / Проверка APK

Expected signing certificate SHA-256:

```text
15f3fd28a0cbe86e0d1e0e98ecf15b24a1b25977d3cf2bb94250fcabc8b92209
```

Optional desktop verification using standard tools:

```sh
sha256sum StreamTube.apk
apksigner verify --verbose --print-certs StreamTube.apk
```

Windows PowerShell file hash:

```powershell
Get-FileHash .\StreamTube.apk -Algorithm SHA256
```

Compare the complete hash and certificate fingerprint, not just a prefix. Stop if verification fails. A matching file hash identifies the expected binary; it is not a guarantee against all security defects.

Сравнивай полные контрольные суммы. При несовпадении не устанавливай APK. Совпадение хеша подтверждает идентичность файла, но не гарантирует отсутствие всех уязвимостей.

## Known limitations / Известные ограничения

Playback startup and quality adaptation depend on the network and device. Long-term recommendation adaptation and final on-device acceptance of build 42 remain unverified.

Скорость запуска и качество воспроизведения зависят от сети и устройства. Долгосрочная адаптация рекомендаций и итоговая приёмка сборки 42 на устройстве ещё не подтверждены.
