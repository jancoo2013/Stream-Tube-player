# Upstream provenance

Source: https://github.com/Avaneesh-Inamdar/Stream-Tube-Desktop

MIT license; copyright (c) 2026 Avaneesh Inamdar. The adjacent LICENSE is the upstream notice (Git blob e2d0293aa9780f295cd8d226d4ba1c8407bcef1b). It applies to upstream material, not a blanket license decision for Videoplayer.

## Task 005 imports

Pinned upstream commit: 44b96efbbcfb13b43e26f72e88d31620317d741c, upstream Cargo version 0.7.2-alpha. Both imported source blobs match the Task 001 audit.

| Upstream path | Source blob | Local path | Changes |
|---|---|---|---|
| src/api/types.rs | a43d364f92856e2659b218c68218e4b40bd37360 | rust/core/src/types.rs | Attribution header; checked storyboard grid multiplication |
| src/api/json.rs | c5394f3c608d088dd58872eceecac14562a7754e | rust/core/src/json.rs | Attribution header; checked/saturating numeric arithmetic; deterministic relative-time reference timestamp |
| Cargo.lock | e3e49774a2cf34b80a41c476c01e144db236d357 | rust/core/Cargo.toml | Pin serde 1.0.229 and serde_json 1.0.154; not a copy of desktop lockfile |

No desktop UI, network transport, extraction, account credentials, release updater, native player or binaries imported. Keep copyright and permission notices in distributed substantial portions, including future APK distribution before Rust is linked in. Independently review transitive dependencies, binary components and third-party terms. Project-wide license remains an owner decision.
