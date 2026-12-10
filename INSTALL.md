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

- Stream Tube 1.7.1 (build 41) is being prepared from the verified REC-17A and UI-05 source; signed APK publication is pending.
- Use the SHA-256 published with the exact signed release. The historical build 39 checksum below does not apply to build 41.
- Public availability is confirmed by the actual published release and its assets.

### APK verification / Проверка APK

Expected SHA-256 for the original signed build 39:

```text
7dcf7d89e078e72c7842faaea1a5f3c572bf1eb3a49405104a63e5b33b52bc86
```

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

## Beta limitations / Ограничения бета-версии

Playback startup and quality adaptation depend on the network and device. The build has passed automated tests; this does not establish reliable operation on every Android device.

Скорость запуска и качество воспроизведения зависят от сети и устройства. Автоматические тесты не заменяют проверку на всех моделях телефонов.
