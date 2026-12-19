# Curetto

Curetto is a local-first Android music player with a hardware-offload-friendly playback
pipeline, a Japanese-aware library cleaner, importable playback statistics, and a
Material 3 Expressive interface. The optional companion `Curetto Bridge` app exposes a
loopback-only MCP endpoint for Open Minis so AI can fill in Japanese sort-key readings.

## Build

```bash
./gradlew spotlessCheck
./gradlew testDebugUnitTest
./gradlew lintDebug
./gradlew assembleRelease
```

The project targets Android 17 (API 37) with minimum API 29. Kotlin is built through AGP's
built-in Kotlin support, and annotations are processed exclusively with KSP. Dependency
versions are managed in `gradle/libs.versions.toml`.

CI runs the same checks on `ubuntu-latest` and is the authoritative build/test environment.
It runs on pushes to `main` and manual dispatches.

Release signing uses GitHub Actions secrets or repository variables
`APK_SIGN_KEYSTORE_BASE64` (the one-line base64 of the JKS keystore),
`APK_SIGN_KEYSTORE_PASSWORD`, `APK_SIGN_KEY_ALIAS`, and `APK_SIGN_KEY_PASSWORD`. Both `:app`
and `:bridge-app` share this configuration, so the signature-protected sort-key provider
stays accessible. Without a configured release keystore, both release APKs fall back to
the shared debug keystore for personal sideload. On pushes to `main`, CI publishes both
APKs to the fixed `curetto-latest` GitHub Release, replacing its assets on every build;
the build/publish handoff artifact is kept for one day.

## Modules

| Module | Responsibility |
|---|---|
| `:core:model` | Pure-JVM domain models and repository/gateway contracts |
| `:core:database` | Room schema, DAOs and preset filter seeding |
| `:core:datastore` | Split Preferences DataStore files: user preferences vs device state |
| `:core:scanner` | MediaStore scanning, pure-Kotlin tag parsing, fingerprints, filters, playlists, backup |
| `:core:playback` | `MediaLibraryService`, ExoPlayer, `PlayerGateway`, play-event tracking, sleep timer |
| `:core:stats` | Listening statistics, recap aggregation and Hi-Res accounting |
| `:core:designsystem` | Material 3 Expressive theme, artwork color extraction and loading, shared UI |
| `:feature:library` | Library tabs, fast index, detail screens, playlist editing, filtered-track audit entry |
| `:feature:player` | Floating mini player and full Now Playing screen |
| `:feature:stats` | Period recap cards, top lists and the 9:16 shareable poster |
| `:feature:settings` | Whitelist/filter rules, audit, playback and theme settings, backup/restore |
| `:app` | Hilt application, navigation shell, manifest, backup rules, FileProvider and R8 config |
| `:bridge-app` | Standalone `Curetto Bridge` companion: loopback Streamable HTTP MCP server, console UI and dataSync foreground service |

The feature modules depend only on `:core:model` and `:core:designsystem`. All other
capabilities are injected through interfaces declared in `:core:model`.

## Adaptive layout

The app shell uses `NavigationSuiteScaffold` for top-level destinations and a list-detail
layout for library details, collapsing to a single pane on compact windows. Album and
artist grids use `GridCells.Adaptive` sized from the user's `GridDensity` preference.

## Playback and privacy notes

- All `ExoPlayer` and audio-focus ownership lives in `CurettoPlaybackService`
  (`MediaLibraryService`, foreground service type `mediaPlayback`). UI talks to it only
  through `PlayerGateway`, which wraps a `MediaController`.
- Audio offload uses Media3's `TrackSelectionParameters.AudioOffloadPreferences`; no
  `AudioProcessor` is installed, and gapless playback is requested while offload is on.
- Playback statistics accumulate listening time only while `isPlaying` is true using
  the monotonic clock, with a 30 second / 80% short-track validity threshold and at
  most one event per playback session.
- The library scan accepts only configured whitelisted directories
  (default `Music/sync/`). List queries use a lightweight `TrackSummaryProjection`
  and never read embedded lyrics.
- Sort keys prefer the AI/manual `track_sort_keys` table, then embedded
  `TITLESORT`/`ARTISTSORT` (`TSOT`/`TSOP`) tags, then local character normalization.
  Kanji titles without a reading stay `sortKey = null` with `needsSortKey = true` for
  Curetto Bridge to resolve. Final comparisons and sections use the Japanese ICU
  collator at PRIMARY strength; hiragana-only titles are converted to full-width
  katakana by code-point offset and no pinyin transliteration is performed.
- Legacy text payloads in ID3v2 tags and `.lrc` files are decoded by the
  zero-dependency `SafeCharsetDecoder` (BOM, strict UTF-8, Windows-31J, GB18030,
  ISO-8859-1 fallback). The main app manifest never requests `INTERNET`; only
  `:bridge-app` declares it.
- `:bridge-app` binds its HTTP MCP server strictly to `127.0.0.1:38420`, speaks MCP
  2026-07-28 (`server/discover`, per-request `_meta`, and the
  `MCP-Protocol-Version`/`Mcp-Method`/`Mcp-Name` headers), requires a per-install
  Bearer token, calls the main app through the signature-protected
  `content://app.curetto.player.sortkey` provider, presents a console UI, and stops
  its dataSync foreground service after 10 idle minutes or from the notification
  stop action.
- `local_device_state.preferences_pb` is explicitly excluded from cloud backup and
  device transfer. Only `curetto.db` and `user_preferences.preferences_pb` are included.
  On first launch after a restore, the device-instance guard clears stale physical
  track rows while keeping play events, playlists, rules and overrides.
