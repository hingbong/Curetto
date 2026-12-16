# Curetto

Curetto is a local-first Android music player with a hardware-offload-friendly playback
pipeline, a Japanese-aware library cleaner, importable playback statistics, and a
Material 3 Expressive interface.

## Build

```bash
./gradlew spotlessCheck
./gradlew testDebugUnitTest
./gradlew lintDebug
./gradlew assembleRelease
```

The project targets Android 17 (API 37 with minor platform 2 for Compose 1.13) and
minimum API 29. The Gradle wrapper pins 9.9.4 (above the 9.6.0 minimum required by
AGP 9.5.1), and builds Kotlin through AGP's built-in Kotlin support; annotations are
processed exclusively with KSP.

CI runs the four commands above on `ubuntu-latest` with JDK 21 and the Android 37.2
platform, and is the authoritative build/test environment.

Release signing is configured through GitHub Actions secrets or repository variables
`APK_SIGN_KEYSTORE_BASE64` (the one-line base64 of the JKS keystore),
`APK_SIGN_KEYSTORE_PASSWORD`, `APK_SIGN_KEY_ALIAS`, and `APK_SIGN_KEY_PASSWORD`. When all
four are present, CI decodes the keystore, signs the release APK, and uploads it as the
`curetto-release-apk` artifact. Without them, such as on fork pull requests, CI still
builds an unsigned release APK.

## Modules

| Module | Responsibility |
|---|---|
| `:core:model` | Pure-JVM domain models and repository/gateway contracts |
| `:core:database` | Room 3 (`androidx.room3`) schema, DAOs, preset filter seeding |
| `:core:datastore` | Split Preferences DataStore files: user preferences vs device state |
| `:core:scanner` | MediaStore scanning, pure-Kotlin tag parsing, fingerprints, filters, playlists, backup |
| `:core:playback` | `MediaLibraryService`, ExoPlayer, `PlayerGateway`, play-event tracking, sleep timer |
| `:core:stats` | Listening statistics, recap aggregation and Hi-Res accounting |
| `:core:designsystem` | Material 3 Expressive theme, artwork color extraction, Coil 3 artwork loading, shared UI |
| `:feature:library` | Library tabs, fast index, detail screens, playlist editing, filtered-track audit entry |
| `:feature:player` | Floating mini player and full Now Playing screen |
| `:feature:stats` | Period recap cards, top lists and the 9:16 shareable poster |
| `:feature:settings` | Whitelist/filter rules, audit, playback and theme settings, backup/restore |
| `:app` | Hilt application, navigation shell, manifest, backup rules, FileProvider and R8 config |

The feature modules depend only on `:core:model` and `:core:designsystem`. All other
capabilities are injected through interfaces declared in `:core:model`.

## Adaptive layout

The app shell uses `NavigationSuiteScaffold` for the three top-level destinations and
`NavDisplay` from Navigation 3 for secondary routes. `rememberListDetailSceneStrategy`
arranges the library root and its album/artist/folder/playlist details in the Material 3
`ListDetailPaneScaffold`, so expanded windows show the list and detail side by side while
compact windows fall back to a single pane. Album and artist grids use
`GridCells.Adaptive` sized from the user's `GridDensity` preference.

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
- `local_device_state.preferences_pb` is explicitly excluded from cloud backup and
  device transfer. Only `curetto.db` and `user_preferences.preferences_pb` are included.
  On first launch after a restore, the device-instance guard clears stale physical
  track rows while keeping play events, playlists, rules and overrides.

## Tooling versions

The module version catalog lives at `gradle/libs.versions.toml`. Key versions:
Gradle 9.9.4, AGP 9.5.1, Kotlin 2.5.0, KSP 2.3.15, Compose BOM 2026.12.00,
Material3 1.5.0, Navigation 3 1.2.2, Room 3.0.3, Media3 1.11.1, Hilt 2.61,
Coil 3.7.0.
