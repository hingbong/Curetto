# Curetto

Curetto is a local-first Android music player with a hardware-offload-friendly playback
pipeline, a Japanese-aware library cleaner, importable playback statistics, and a
Material 3 Expressive interface. The optional companion package is now the unified
headless `Curetto Add-ons` app (`app.curetto.addons`), which hosts add-ons such as
MCP Bridge. The main app renders add-on UIs from their declarative schema and keeps
zero network permission.

## Build

```bash
./gradlew spotlessCheck
./gradlew testDebugUnitTest
./gradlew :core:addon-api:test
./gradlew lintDebug
./gradlew assembleRelease
```

`testDebugUnitTest` does not cover `:core:addon-api` because it is a pure-JVM module, so
the contract tests are run explicitly with `:core:addon-api:test`.

The project targets Android 17 (API 37) with minimum API 29. Kotlin is built through AGP's
built-in Kotlin support, and annotations are processed exclusively with KSP. Dependency
versions are managed in `gradle/libs.versions.toml`.

CI runs the same checks on `ubuntu-latest` and is the authoritative build/test environment.
It runs on pushes to `main` and manual dispatches.

Release signing uses GitHub Actions secrets or repository variables
`APK_SIGN_KEYSTORE_BASE64` (the one-line base64 of the JKS keystore),
`APK_SIGN_KEYSTORE_PASSWORD`, `APK_SIGN_KEY_ALIAS`, and `APK_SIGN_KEY_PASSWORD`. Both `:app`
and `:bridge-app` share this configuration, so the signature-protected sort-key provider
and add-on control provider stay accessible. Without a configured release keystore, both
release APKs fall back to the shared debug keystore for personal sideload. On pushes to
`main`, CI publishes `Curetto-release.apk` and `Curetto-Addons-release.apk` to the fixed
`curetto-latest` GitHub Release, replacing its assets on every build; the build/publish
handoff artifact is kept for one day.

## Modules

| Module | Responsibility |
|---|---|
| `:core:model` | Pure-JVM domain models and repository/gateway contracts, including `AddonGateway` |
| `:core:addon-api` | Pure-JVM add-on contract module: `AddonContract`, descriptor/status/action/effect/UI-schema models, and `AddonCodec` (no Android/Compose/Hilt dependencies) |
| `:core:database` | Room schema, DAOs and preset filter seeding |
| `:core:datastore` | Split Preferences DataStore files: user preferences vs device state |
| `:core:scanner` | MediaStore scanning, pure-Kotlin tag parsing, fingerprints, filters, playlists, backup |
| `:core:playback` | `MediaLibraryService`, ExoPlayer, `PlayerGateway`, play-event tracking, sleep timer |
| `:core:stats` | Listening statistics, recap aggregation and Hi-Res accounting |
| `:core:designsystem` | Material 3 Expressive theme, artwork color extraction and loading, shared UI |
| `:feature:library` | Library tabs, fast index, detail screens, playlist editing, filtered-track audit entry |
| `:feature:player` | Floating mini player and full Now Playing screen |
| `:feature:stats` | Period recap cards, top lists and the 9:16 shareable poster |
| `:feature:settings` | Whitelist/filter rules, audit, playback and theme settings, backup/restore, and the add-on list/detail schema renderer |
| `:app` | Hilt application, navigation shell, manifest, backup rules, FileProvider and R8 config |
| `:bridge-app` | Headless `app.curetto.addons` companion container (no launcher entry): signature-protected `AddonsControlProvider` (authority `app.curetto.addons.control`), `AddonRegistry`, transparent `AddonPermissionActivity`, and the MCP Bridge add-on `mcp_bridge` with a loopback Streamable HTTP MCP server and dataSync foreground service |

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
  the MCP Bridge add-on to resolve. Final comparisons and sections use the Japanese ICU
  collator at PRIMARY strength; hiragana-only titles are converted to full-width
  katakana by code-point offset and no pinyin transliteration is performed.
- Legacy text payloads in ID3v2 tags and `.lrc` files are decoded by the
  zero-dependency `SafeCharsetDecoder` (BOM, strict UTF-8, Windows-31J, GB18030,
  ISO-8859-1 fallback). The main app manifest never requests `INTERNET`; only
  `:bridge-app` declares it.
- Add-ons are discovered through the shared signature-level permission
  `app.curetto.player.permission.ADDON_ACCESS` and the host's
  `<queries><intent><action android:name="app.curetto.player.action.ADDON" /></intent></queries>`
  declaration (no `QUERY_ALL_PACKAGES`). The host verifies provider package signatures at
  runtime before using them and keeps zero `INTERNET` permission.
- The MCP Bridge add-on hosted by `Curetto Add-ons` (`app.curetto.addons`) binds its
  HTTP MCP server strictly to `127.0.0.1:38420`, speaks MCP 2026-07-28
  (`server/discover`, per-request `_meta`, and the
  `MCP-Protocol-Version`/`Mcp-Method`/`Mcp-Name` headers), requires a per-install Bearer
  token, calls the main app through the signature-protected
  `content://app.curetto.player.sortkey` provider, renders its UI through the host
  schema renderer, and stops its dataSync foreground service after 10 idle minutes or
  from the notification stop action. The old `Curetto Bridge` app cannot be upgraded
  over to `Curetto Add-ons`, so users must manually uninstall it first.
- `local_device_state.preferences_pb` is explicitly excluded from cloud backup and
  device transfer. Only `curetto.db` and `user_preferences.preferences_pb` are included.
  On first launch after a restore, the device-instance guard clears stale physical
  track rows while keeping play events, playlists, rules and overrides.

## Add-ons and Android 17

### Multi-add-on provider protocol

A single add-on package can expose multiple add-ons keyed by `(packageName, addonId)`.
Providers answer host queries through the signature-protected provider protocol with
`list_addons`, `describe`, `status`, `action`, and `stop`. Every payload is JSON encoded
with `AddonCodec`, which uses a `type` discriminator and explicit `@SerialName`
annotations so models survive R8 full mode.

### Host UI and local effects

`:feature:settings` provides the Add-ons list and detail screens (`AddonsScreen` and
`AddonDetailScreen`), the `AddonsKey` / `AddonDetailKey` navigation keys, and the
declarative schema renderer. Add-on actions return `AddonEffect`s that the host executes
locally: clipboard copies (marked with `ClipDescription.EXTRA_IS_SENSITIVE` on API 33+),
explicit `startForegroundService` starts, system settings intents, and launches of the
add-on's transparent permission activity. The host deep-links to a specific add-on
through `AddonContract.EXTRA_OPEN_ADDON_PACKAGE` and
`AddonContract.EXTRA_OPEN_ADDON_ID`, landing on `Settings -> Add-ons -> detail`.

### Android 17 notes

- Loopback traffic to `127.0.0.1` does not require `ACCESS_LOCAL_NETWORK`, and neither app
  requests that permission.
- Android 17 blocks cross-profile loopback traffic, so MCP clients must run in the same
  profile as `app.curetto.addons`.
- The `dataSync` foreground service has a 6 hour / 24 hour UID quota. When it expires,
  `onTimeout()` stops the service and marks the shared
  `AddonRuntimeState.dataSyncQuotaExhausted` flag. The user can recover with the Reset
  Quota action, which briefly launches the transparent `AddonPermissionActivity` to bring
  the add-on package to the foreground before clearing the flag.
- `Curetto Add-ons` has no launcher entry. Force-stopped (`FLAG_STOPPED`) add-ons show a
  warning badge with actions to activate the add-on's transparent permission activity (when
  its descriptor declares one) and to open the system app-details screen.
- When battery optimization is active, the battery action launches the system exemption
  prompt from the add-on's transparent `AddonPermissionActivity`, falling back to the app
  details screen if the prompt is unavailable. Systems that hide iconless add-ons from
  battery optimization lists may still require allowing background activity in app launch
  settings.
- The add-on app's network security config disallows cleartext traffic except for
  `127.0.0.1` and `localhost`.
- The old `Curetto Bridge` app must be uninstalled manually; it cannot be upgraded over
  to `app.curetto.addons`.

### Adding a new add-on

Implement `AddonHandler` in a new `xxx.*` package under `app.curetto.addons`, then append
one line for it to `AddonRegistry.handlers`. No main-app changes are needed if only the
existing declarative schema elements are used. Add proguard keep rules for any new
polymorphic models. The `:bridge-app` module directory may be renamed later; it is kept
as `:bridge-app` for now.
