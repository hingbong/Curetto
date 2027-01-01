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
./gradlew :core:model:test
./gradlew :core:addon-api:test
./gradlew lintDebug
./gradlew assembleRelease
```

`testDebugUnitTest` does not cover `:core:model` or `:core:addon-api` because they are
pure-JVM modules, so those tests are run explicitly with `:core:model:test` and
`:core:addon-api:test`.

The project targets and requires Android 17 (API 37). Kotlin is built through AGP's
built-in Kotlin support, and annotations are processed exclusively with KSP. Dependency
versions are managed in `gradle/libs.versions.toml`.

CI runs the same checks on `ubuntu-26.04-arm` and is the authoritative build/test environment.
It runs on pushes to `main` and manual dispatches; pull requests do not trigger CI.
Staging the release APKs, publishing them as the latest GitHub Release, and pruning Actions
caches are gated on `github.ref == 'refs/heads/main'`, so a manual dispatch on `main` publishes
exactly like a push; a dispatch on any other ref builds without publishing. A publishing run
checks that `refs/heads/main` still points to the built commit, uploads `Curetto-release.apk`
and `Curetto-Addons-release.apk` to a draft `build-<run-id>-<short-sha>` release, verifies both
assets, promotes the draft to the latest release atomically, and then removes superseded
automated build releases (and any legacy `curetto-latest` release/tag).

Release signing is read per module from environment variables only (no Gradle properties):
`CURETTO_KEYSTORE_PATH` or `APK_SIGN_KEYSTORE_PATH` must point at an existing keystore file,
with `CURETTO_KEYSTORE_PASSWORD` / `APK_SIGN_KEYSTORE_PASSWORD`, an alias
(`CURETTO_KEYSTORE_KEY_ALIAS`, `CURETTO_KEYSTORE_ALIAS`, `CURETTO_KEY_ALIAS` or
`APK_SIGN_KEY_ALIAS`) and a key password (`CURETTO_KEYSTORE_KEY_PASSWORD`,
`CURETTO_KEY_PASSWORD` or `APK_SIGN_KEY_PASSWORD`). Both `:app` and `:bridge-app` read the
same variables, so a configured release keystore signs both APKs with one certificate and the
signature-protected sort-key provider and add-on control provider stay accessible.
`APK_SIGN_KEYSTORE_BASE64` is consumed by CI only: the workflow base64-decodes it to
`$RUNNER_TEMP/curetto-release.jks` and exports the `*_KEYSTORE_PATH` and `CURETTO_*` variables
above. Without any release signing environment variables set, both `:app` and `:bridge-app`
fall back to AGP's default `debug` signing config (`~/.android/debug.keystore`, created
automatically by AGP on demand), so fallback builds share the same certificate and the
signature-protected providers stay accessible. Setting only a subset of the signing
variables (or pointing at a missing keystore file) fails the Gradle configuration with an
error, and CI on `main` requires `APK_SIGN_KEYSTORE_BASE64` so debug-signed APKs are never
published as the latest GitHub Release.

## Modules

| Module | Responsibility |
|---|---|
| `:core:model` | Pure-JVM domain models and repository/gateway contracts, including `AddonGateway` |
| `:core:addon-api` | Pure-JVM add-on contract module: `AddonContract`, descriptor/status/action/effect/UI-schema models, and `AddonCodec` (no Android/Compose/Hilt dependencies) |
| `:core:database` | Room schema, DAOs and preset filter seeding |
| `:core:datastore` | Split Preferences DataStore files: user preferences vs device state |
| `:core:scanner` | MediaStore scanning, pure-Kotlin tag parsing, fingerprints, filters, playlists, backup |
| `:core:playback` | `MediaSessionService`, ExoPlayer, `PlayerGateway`, play-event tracking, sleep timer |
| `:core:stats` | Listening statistics, recap aggregation and Hi-Res accounting |
| `:core:designsystem` | Material 3 theme (Expressive light fallback, baseline dark fallback), artwork color extraction and loading, shared UI |
| `:feature:library` | Library tabs, fast index, detail screens, playlist editing |
| `:feature:player` | Floating mini player and full Now Playing screen |
| `:feature:stats` | Period recap cards, Top 10 lists and the 9:21 shareable poster |
| `:feature:settings` | Whitelist/filter rules, the filtered-track audit (`FilterAuditScreen`), playback and theme settings, backup/restore, and the add-on list/detail schema renderer |
| `:app` | Hilt application, navigation shell, manifest, backup rules, FileProvider and R8 config |
| `:bridge-app` | Headless `app.curetto.addons` companion container (no launcher entry): signature-protected `AddonsControlProvider` (authority `app.curetto.addons.control`), `AddonRegistry`, transparent `AddonPermissionActivity`, and the MCP Bridge add-on `mcp_bridge` with a loopback Streamable HTTP MCP server and a `specialUse` foreground service |

The feature modules depend only on `:core:model` and `:core:designsystem`. All other
capabilities are injected through interfaces declared in `:core:model`.

## Adaptive layout

The app shell uses `NavigationSuiteScaffold` for top-level destinations and a list-detail
layout for library details, collapsing to a single pane on compact windows. Album and
artist grids use `GridCells.Adaptive` sized from the user's `GridDensity` preference.

## Design system

`CurettoTheme` wraps `MaterialExpressiveTheme` with an Expressive motion scheme. Colors come
from artwork or the system dynamic palette; with neither available `defaultColorScheme()` uses
`expressiveLightColorScheme()` in light mode and the baseline `darkColorScheme()` in dark
mode, and artwork-seeded schemes start from the baseline `lightColorScheme()` /
`darkColorScheme()` roles. The dark fallback is not Expressive because the pinned Material3
(`1.5.0`, resolved by `compose-bom` `2026.12.00`) exposes no dark Expressive color-scheme
factory.

## Playback and privacy notes

- All `ExoPlayer` and audio-focus ownership lives in `CurettoPlaybackService`
  (`MediaSessionService`, foreground service type `mediaPlayback`). UI talks to it only
  through `PlayerGateway`, which wraps a `MediaController`. The service publishes no
  browsable tree, so the manifest declares only `androidx.media3.session.MediaSessionService`
  and no `MediaLibraryService` browse action or library callbacks remain. `exported="true"`
  allows SystemUI lockscreen/notification controls, Bluetooth AVRCP, wired media buttons and
  external Media3 controllers to connect with standard session and player commands, while
  the internal `CMD_MARK_MANUAL_SELECTION` custom command is restricted to the app's own UID.
- Audio offload uses Media3's `TrackSelectionParameters.AudioOffloadPreferences`; no
  `AudioProcessor` is installed, and gapless playback is requested while offload is on.
- Playback statistics accumulate listening time only while `isPlaying` is true using
  the monotonic clock, with a 30 second / 80% short-track validity threshold and at
  most one event per playback session. Artist rankings credit each valid play once to
  the lead credited artist, so a group or duet play is not counted for every member.
- The library scan accepts only configured whitelisted directories
  (default `Music/sync/`). List queries use a lightweight `TrackSummaryProjection` and the
  sort-key bridge reads a dedicated `TrackSortKeyBridgeRow`; neither selects
  `embeddedLyrics`. The only live full-row read is the single-track detail path
  (`TrackDao.getEntity`, used by `getTrackDetail`/`getTrackLyrics`).
- Sort keys prefer the AI/manual `track_sort_keys` table, then embedded
  `TITLESORT`/`ARTISTSORT` (`TSOT`/`TSOP`) tags, then local character normalization.
  Kanji titles without a reading stay `sortKey = null` with `needsSortKey = true` for
  the MCP Bridge add-on to resolve. In-memory track comparisons use the Japanese ICU
  collator at PRIMARY strength (katakana sort keys are converted to full-width
  hiragana by code-point offset), while section labels come from
  `JapaneseSortText.sectionKey` (`A-Z`, base-hiragana kana rows, Hangul, or fixed
  kanji/other buckets). `TrackDao` paged SQL queries instead order by first-code-point
  script category buckets (`CASE`) plus `COLLATE NOCASE` text comparison.
- Legacy text payloads in ID3v2 tags and `.lrc` files are decoded by the
  zero-dependency `SafeCharsetDecoder` (BOM for UTF-8/UTF-16LE/UTF-16BE, strict UTF-8,
  then Windows-31J and GB18030 trial decodes that are scored against each other with
  Windows-31J winning a tie, ISO-8859-1 as the final fallback). The main app manifest
  never requests `INTERNET`; only `:bridge-app` declares it.
- Add-ons are discovered through the shared signature-level permission
  `app.curetto.player.permission.ADDON_ACCESS` and the host's
  `<queries><intent><action android:name="app.curetto.player.action.ADDON" /></intent></queries>`
  declaration (no `QUERY_ALL_PACKAGES`). The host verifies provider package signatures at
  runtime before using them and keeps zero `INTERNET` permission.
- The MCP Bridge add-on hosted by `Curetto Add-ons` (`app.curetto.addons`) binds its
  HTTP MCP server to loopback only (`127.0.0.1`) on a user-configurable port
  (1024-65535, default 38420), speaks MCP 2026-07-28
  (`server/discover`, per-request `_meta`, and the
  `MCP-Protocol-Version`/`Mcp-Method`/`Mcp-Name` headers), requires a per-install Bearer
  token, calls the main app through the signature-protected
  `content://app.curetto.player.sortkey` provider, renders its UI through the host
  schema renderer, and stops its `specialUse` foreground service after a configurable idle
  timeout (10, 30 or 60 minutes, default 10) or from the notification stop action. The
  old `Curetto Bridge` app cannot be upgraded over to `Curetto Add-ons`, so users must
  manually uninstall it first.
- `local_device_state.preferences_pb` and `curetto_addon_discovery.preferences_pb` are
  excluded from cloud backup and device transfer. `curetto.db` together with its `-wal`
  and `-shm` sidecars, and `user_preferences.preferences_pb`, are included.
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
locally: clipboard copies (marked with `ClipDescription.EXTRA_IS_SENSITIVE`),
explicit `startForegroundService` starts, system settings intents, and launches of the
add-on's transparent permission activity (`LaunchAddonPermissionActivity`). For that
activity the host forwards the notification, battery-optimization and local-network
flags (`AddonContract.EXTRA_REQUEST_LOCAL_NETWORK`, etc.), and forwards a non-null
`startServiceClassName` as `AddonContract.EXTRA_START_SERVICE_CLASS`. The host deep-links
to a specific add-on through `AddonContract.EXTRA_OPEN_ADDON_PACKAGE` and
`AddonContract.EXTRA_OPEN_ADDON_ID`, landing on `Settings -> Add-ons -> detail`.

### Android 17 notes

- `ACCESS_LOCAL_NETWORK` (API 37, dangerous runtime permission) is declared by
  `:bridge-app` and required before the loopback server binds. While it is missing,
  the bridge's `start` action reports handled success (`success = true`, `message = null`,
  so no error snackbar) with a `LaunchAddonPermissionActivity` effect carrying
  `requestLocalNetwork = true` and `startServiceClassName` set to `BridgeMcpService`'s
  class name. The transparent activity requests notifications (if needed) and then
  local network sequentially via `ActivityResultContracts.RequestPermission`. Only
  when local network is actually granted and the requested service class name exactly
  matches `BridgeMcpService` does it call `ContextCompat.startForegroundService` to
  start the service (a denied permission never starts it); it then continues the
  original battery-optimization exemption flow or calls `finish()`. `BridgeMcpService`
  itself still refuses to bind the socket without permission, and the activity still
  prompts whenever local network is missing even if the host did not forward
  `AddonContract.EXTRA_REQUEST_LOCAL_NETWORK`, so a host that predates the extra works.
- Android 17 blocks cross-profile loopback traffic, so MCP clients must run in the same
  profile as `app.curetto.addons`.
- The bridge foreground service is `specialUse` (`FOREGROUND_SERVICE_SPECIAL_USE` plus the
  `android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE` `<property>`) and passes
  `FOREGROUND_SERVICE_TYPE_SPECIAL_USE` to `startForeground`. `specialUse` has **no** platform
  time limit.
- Because no declared foreground-service type has a platform time limit, `Service.onTimeout()`
  is never called and the service overrides nothing: it stops only on the configured idle
  timeout, on an explicit stop, or when it fails to start.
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
