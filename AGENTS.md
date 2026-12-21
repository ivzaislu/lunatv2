# LunaTV — agent instructions

Scope: repository root, branch `dev/kotlin`. Kotlin Android TV / Google TV IPTV/VOD player. Optimize for weak Android TV 11 devices (API 30), not desktop performance.

## Work efficiently

- Read this file first. Check the current branch, working tree and relevant diff. Preserve existing user changes. `main` and `dev/vod` are reference-only; never modify them as part of Kotlin work.
- Follow the user's requested scope and the current priority at the top of `docs/ROADMAP.md`. Read only its relevant headings and recent entries for the task; later corrections supersede earlier notes. README and ARCHITECTURE contain historical information; verify behavior in current code.
- Use `rg --files`, `rg -n`, targeted file reads and nearby tests. Trace the affected call chain, not the entire repository. Expand the search only when evidence requires it. Do not reread unchanged files or dump full trees/logs.
- Reuse existing components and contracts. Make the smallest coherent fix; avoid unrelated cleanup, speculative abstractions, dependency upgrades and premature implementation of later roadmap stages.
- For a bug, reproduce or identify the actual failing path; add a focused regression. Do not invent provider responses, performance numbers or device-test results. If evidence is missing, state the limitation.
- For major features only, review relevant prior implementations in Luna Java, Tiviate or Tuneline as required by the roadmap. Compare behavior; do not copy GPL code/assets without provenance, license and attribution review.

## Code map (search by filename)

`core/src/main/kotlin/app/lunatv/core/` — JVM-only models, protocols, parsers, policies.
`app/src/main/kotlin/app/lunatv/player/` — Android integration; paths below are relative to this root.

| Task | Start here |
| --- | --- |
| App lifecycle / DI | `LunaApplication.kt` (`AppGraph`), `MainActivity.kt` |
| Navigation / D-pad / focus | `ui/LunaApp.kt`, `navigation/`, `ui/components/MainMenu.kt`, `FocusReturn.kt`, `BrowseRemote.kt` |
| Sources / sessions / import | `data/SourceRepository.kt`, `M3uCatalogImporter.kt`, `CatalogStore.kt`, `CatalogReader.kt`, `ui/sources/`; core `Provider.kt`, `M3uParser.kt`, `XtreamApi.kt`, `StalkerApi.kt`, `VPortalApi.kt` |
| Live TV / preview | `ui/catalog/`, `ui/player/ChannelPreview.kt`, `playback/LiveZap.kt` |
| EPG / catch-up | `data/EpgService.kt`, `EpgCacheDatabase.kt`, `XmltvGuideRepository.kt`, `ArchiveMarkCache.kt`, `ui/guide/`; core `XmltvParser.kt`, `M3uCatchupResolver.kt`, `Guide*.kt` |
| Movies / series / VPortal | `ui/vod/`, `data/MovieRepositoryFactory.kt`, `Xtream*Repository.kt`, `Vod*Cache.kt`; core `*VodRepository.kt`, `Stalker*Repository.kt`, `VPortal*Repository.kt` |
| Favorites / history | `ui/library/`, `data/LibraryRepository.kt`, `LibraryTitleCodec.kt`, core `Library.kt`, `ArchiveHistory.kt` |
| Playback / OSD / AFR / audio | `playback/PlaybackOwner.kt`, `PlaybackSession.kt`, `Media3Engine.kt`, `AudioRenderers.kt`, `DisplayRefresh.kt`, `ui/player/`; core `SessionPolicy.kt`, `StreamWatchdog.kt`, `PlaybackPreferences.kt` |
| Artwork / TMDB | `data/artwork/`, `data/TmdbSettings.kt`, `TmdbArtworkFallback.kt`, `ui/components/ArtworkImage.kt`; core `Tmdb*` |
| Settings / LAN | `ui/settings/`, `data/SettingsRepository.kt`, `LanServerController.kt`, `LanSettingsBackend.kt`; core `LanImportServer.kt`, `LanSettingsPanel.kt` |
| Storage / migrations | `data/LunaDatabase.kt`, `ConnectionCipher.kt`, `CredentialsMigration.kt`, `app/schemas/` (repo-relative) |

Tests mirror the packages under `core/src/test/kotlin/` and `app/src/test/kotlin/`. Follow existing JUnit, MockWebServer and Robolectric patterns.

## Non-negotiable invariants

- Keep `core` Android-free. Use existing `AppGraph`, repositories, coroutine scopes and shared TV/LAN settings. No duplicate engines, stores or caches without a justified requirement.
- Preserve source/media/episode identities, source revision checks, existing settings and user data. Keep catalog publication atomic; failures/cancellation must not erase the last valid snapshot. Do not confuse an incomplete provider page with an empty result.
- Keep I/O, parsing and expensive work off the UI thread; propagate cancellation and discard stale results. Use bounded pages, caches, concurrency and retries. No extra network requests on every focus change, per-item Keystore calls or unbounded prefetch. Do not increase RAM/disk budgets without justification; measure on TV before claiming gains.
- UI: preserve existing Luna theme/components and D-pad/OK/Back behavior, distinct focus vs selection, nested Back handling and focus restoration. All visible strings in `app/src/main/res/values{,-ru,-de}/strings.xml` (EN/RU/DE). Check 720p/1080p layouts. Do not redesign unaffected screens.
- Playback: use the common owner/session/Media3 engine. Resolve fresh URLs at playback/reconnect, retain the established retry/watchdog and resume policies; do not retry explicit auth rejection automatically. Preserve lifecycle cleanup, track selection, audio/AFR and exact media kind. EPG progress is not playback seekability; a bookmark is not a recording or guaranteed archive availability.
- Storage: primary Room DB is v5, EPG has its own disposable DB. No destructive migration of current user data, ID/encoding changes, new tables or cache partitions without need. If schema changes, commit generated schemas and test migration. Preserve legacy library encodings (`LUNA_VOD1`, `LUNA_VOD2`).
- Security: retain existing credential/TMDB-key encryption policy; do not encrypt catalogs or metadata per item. Never log secrets, raw credential-bearing URLs, headers, MACs or tokens. Do not persist temporary session tokens/playback URLs or credential-bearing artwork URLs in library metadata. Do not weaken TLS, provider auth, LAN PIN/session/subnet checks or expose stored secrets through the browser API. Use existing validation and redaction paths.

## Build and verification

Toolchain: JDK 17, Gradle 8.9, AGP 8.7.3, Kotlin 2.0.21, SDK 35, minSdk 24; Media3 1.5.1. Application ID: `app.lunatv.player.next`. Use the installed Gradle if no wrapper exists.

Run the narrowest relevant tests first (replace `*FooTest` with the actual test class):

```sh
gradle :core:test --tests '*FooTest'
gradle :app:testDebugUnitTest --tests '*FooTest'
```

Full CI checks (`.github/workflows/ci.yml`):

```sh
gradle :core:test :app:testDebugUnitTest --no-daemon --stacktrace
gradle :app:minifyPerformanceWithR8 --no-daemon --stacktrace
git diff --check
```

CI also verifies committed Room schemas and the pinned FFmpeg AAR. App builds need `libs/lunatv-ffmpeg-media3-1.5.1-ffmpeg-6.1.4-r1.aar` and matching `.aar.sha256`. If missing, use the matching CI artifact; see `docs/FFMPEG.md`. Do not bypass verification or rebuild native code for unrelated tasks. No APK assembly/installation/distribution unless explicitly requested. Use `performance` for on-device measurements. Never commit build outputs, local SDK paths, keys or downloaded AARs.

## Finish a task

- Review the scoped diff, add/update focused tests, and run applicable checks. Check the CI result for the actual changed commit when available; distinguish passed, failed and not run. No APK/device claims from JVM tests or R8 success.
- After a completed development slice, append a short factual entry to `docs/ROADMAP.md`: change, regressions, verification and outstanding limits. Update specialist docs only for changed contracts; do not duplicate the historical log here.
- Final report: what changed, key files, actual checks/results, blockers and remaining TV/provider verification. Keep it concise. No repetitive summaries or unrelated suggestions.
