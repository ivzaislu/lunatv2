# BENCHMARKS.md — Baseline Analysis & Measurement Plan

Task: Performance Optimization — Faster Startup & Faster Playlist Loading (spec 004)
Phase 1 deliverable: static findings, device measurement procedure, and go/no-go
verdict per candidate file. **No source code was changed in this phase.**

> Environment note: local build/test is impossible in this workspace (no gradlew,
> no gradle on PATH, java blocked, adb blocked). All findings below are static
> (code reading with line references). Device numbers must be captured by the
> procedure in §2 before any Phase 2/3 change is accepted.

---

## 1. Static findings per candidate file

### 1.1 `app/src/main/kotlin/app/lunatv/player/LunaApplication.kt` (AppGraph)

Startup critical path facts:

- **Line 34–35**: `AppGraph` itself is created lazily (`lazy { AppGraph(this) }`),
  so `init` runs on first `graph` access — i.e. during `MainActivity`/`LunaApp`
  composition (`LunaApp.kt:147`), not in `Application.onCreate`.
- **Lines 156–158** (`init`): three eager touches on the graph-creation path:
  - `lanServer` (line 119 delegate) → constructs `LanServerController`, whose
    `init` (`LanServerController.kt:33–40`) launches a coroutine on
    `historyScope` (IO). The constructor itself does no blocking I/O; the
    listener only binds when `settings.lanServerEnabled` is true (off by
    default, spec §Service URLs).
  - `liveLogoSettings` (lines 111–113) → `settings.liveLogoSettings.stateIn(
    historyScope, SharingStarted.Eagerly, null)`. Forces `SettingsRepository`
    construction (DataStore `preferencesDataStore`, `SettingsRepository.kt:13,42–43`)
    and starts an eager collector on IO.
  - `liveLogoVersions` (lines 114–117) → `database.catalog().logoVersions()`
    mapped + `stateIn(historyScope, Eagerly, emptyMap())`. Forces Room database
    construction and starts an **eager Room query flow** on IO at graph init.
- **Lines 160–170**: default-source index warm-up. Correctly guarded:
  - Line 163: skipped entirely when `resumeLastLive && library.lastLive() != null`
    (invariant comment line 162: "Do not warm a second large index").
  - Otherwise runs `catalogReader.index(it)` on `historyScope` (IO) — this is
    the same `CatalogIndexCache` path the UI uses, so it can *warm* the cache
    for the first catalog open, but it also **competes for IO/Room with the
    startup UI path** when resume-live is off.
- **Lines 171–210**: all maintenance workers are deferred with `delay(3_000)`
  and serialized through the `maintain` Mutex — already off the critical path.
- **Line 209**: `settings.diagnosticsEnabled` collector — DataStore read on IO,
  negligible.
- **Lines 136–153** (`trimMemory`): `isInitialized()` guards mean any delegate
  whose initialization timing changes must keep these guards correct.

Static conclusion: the only startup-path work that is *not* already deferred is
the three eager touches (lines 156–158) and the warm-up (160–170). Whether they
cost measurable time depends on device numbers (§2.1): `CHANNELS_READY`
elapsed vs. the `INDEX_DONE`/warm-up overlap.

### 1.2 `app/src/main/kotlin/app/lunatv/player/ui/LunaApp.kt`

- **Lines 168–184**: `startupPending` gate. The only startup work is
  `withTimeoutOrNull(4_000L) { graph.prepareStartupLive { ... } }` (line 176),
  bounded by a 4 s timeout, and `finally { startupPending = false }` (line 182)
  guarantees the loading screen always resolves.
- **Lines 187–193**: EPG workers (`warmBindingsWhileStarted`,
  `refreshWhileStarted`) start **only after** `startupPending` is false —
  already deferred, comment at 185–186 confirms intent.
- **Lines 150–165**: `PlaybackOwner`/`PlaybackSession`/`Media3Engine` are
  constructed in `remember` — object construction only, no I/O.
- `prepareStartupLive` (`playback/StartupLive.kt:11–28`) is local-only:
  DataStore reads, `library.lastLive()`, `reader.index(source)` (cache-backed),
  `withGroups` on `Dispatchers.Default`. No network. It returns `null`
  immediately when resume-live is off or no last-live exists.

Static conclusion: no blocking work precedes first render; the resume path is
timeout-bounded and the EPG workers are already deferred. No concrete defect
found.

### 1.3 `app/src/main/kotlin/app/lunatv/player/data/CatalogIndexCache.kt`

- **Lines 37–75** (`get`): RAM fast path **outside** the lock (line 48), then
  `lock.withLock` for disk restore / build. Counters: `hits`, `diskHits`,
  `builds`, `lastMs` (lines 26–31) — exposed via `stats()`.
- **Lines 92–126** (`read`): disk restore is a single sequential
  `DataInputStream` pass over an `AtomicFile` with CRC32 verification,
  `checkActive()` every 128 rows (lines 108, 112). Corrupt/stale file →
  `atomic.delete(); null` (line 125) → falls through to fresh build. This is
  already the minimal I/O shape for the format.
- **Lines 128–168** (`write`): disk write happens **synchronously inside
  `get`** (line 56: `build().also { ...; write(it) }`) — the first cold build
  pays serialization + file write + directory listing/pruning (lines 159–164)
  before the index is returned. This is a candidate cost, but moving it would
  change durability semantics (a crash before write would lose the cache file);
  only justified if cold-build `lastMs`/`INDEX_DONE` shows it dominates.
- **Lines 61–71**: RAM admission — entries evicted when `weight > ramLimit` or
  more than 3 entries; low-RAM limit is 4 MB vs 12 MB (`LunaApplication.kt:76–77`).
  Bounds must not be weakened (spec edge case 1).
- **Line 130**: indexes > 32 MB estimated are never written to disk — such
  sources rebuild from SQLite on every cold start.

Static conclusion: hit path is already optimal (lock-free RAM hit). The only
structural cost is the synchronous disk write on cold build. Verdict depends on
§2.3 numbers (cold-disk `INDEX_DONE` + `lastMs` vs. warm `lastMs`).

### 1.4 `app/src/main/kotlin/app/lunatv/player/data/CatalogReader.kt`

- **Lines 170–176** (`index`): generation validated **before** (line 171) and
  **after** (line 174) the cache get — correctness contract, never weaken.
- **Lines 178–209** (`buildIndex`): paged Room reads, page size **1000**
  (line 190), each page inside its own transaction that re-runs `validate()`
  (lines 188–191) — i.e. 2 extra indexed SELECTs per page (`dao.source`,
  `dao.run`, lines 141–142). For a 10 000-entry source that is 10 pages →
  ~30 small extra queries. `ensureActive()` per page and per row (lines 187,
  194) — cancellation contract, keep.
- **Line 200**: `PlaylistIndex.build` runs on the IO dispatcher inside
  `withContext(Dispatchers.IO)`; it is CPU-bound (SHA-256 per seed,
  `PlaylistIndex.kt:179–209`) but IO pool is wide, so starvation is unlikely.
- **Lines 203–204**: `INDEX_DONE ELAPSED_MS` already emitted — this is the
  measurement source; no new instrumentation needed.
- **Line 160**: `indexStats()` exposes cache counters (surfaced in Settings →
  Diagnostics → Memory, `DiagnosticPages.kt:161`).

Static conclusion: per-page `validate()` overhead is real but small (indexed
point queries); page size 1000 is a reasonable trade-off (fewer transactions
vs. memory). Only a go if §2.3 shows build (not restore) dominating with a
large source.

### 1.5 `core/src/main/kotlin/app/lunatv/core/PlaylistIndex.kt`

- **Lines 179–209** (`build`): one SHA-256 digest per seed (`PlaylistIdentity.digest`,
  lines 181–186), plus a second digest only for duplicate bases (lines 194–200).
  `checkCanceled()` every 128 rows. Algorithmically already minimal: O(n)
  digests + O(n) map/bucket inserts.
- **Lines 162–177** (`restore`): O(n) validation + bucket rebuild; called only
  from `CatalogIndexCache.read` after the file pass.
- **Lines 111–132** (`withGroups`): short-circuits when no policy restricts
  (line 112) and when visible == groups (line 127) — the common case is free.

Static conclusion: no hotspot evidence in code; the spec explicitly forbids
rewriting `PlaylistIndex` in a quick refactor. Default: no change.

---

## 2. Device measurement procedure (existing instrumentation only)

All measurements on the **performance** build variant (README: "Build for
performance measurement"; profileable, R8, non-debuggable). Same TV, same
playlists, same settings, same cache state for baseline vs. post-change
comparisons. No debugger attached.

### 2.0 Build & install

```bash
gradle :app:assemblePerformance
gradle :app:installPerformance
# APK: app/build/outputs/apk/performance/app-performance.apk
```

### 2.1 Cold-start measurement (`LunaStartup` tag)

Instrumentation: `StartupTrace` (`Diagnostics.kt:77–87`) logs to tag
`LunaStartup` (wired at `LunaApplication.kt:43`). `CHANNELS_READY` is marked
once per process when the catalog first has non-empty, non-loading, non-filtering
rows (`CatalogScreen.kt:67–70`); `CACHED_EPG_READY` when cached EPG programmes
first render (`GuideScreen.kt:184`).

```bash
adb logcat -c
adb shell am force-stop app.lunatv.player   # debug/performance share applicationId
adb logcat -s LunaStartup &
adb shell am start -W app.lunatv.player/.MainActivity
# wait until the channel list is visible, then Ctrl-C
```

Record: `CHANNELS_READY ELAPSED_MS=… ROWS=…` (and `CACHED_EPG_READY` if the
guide is embedded). Repeat ≥5 times after force-stop; record median.
Also record `am start -W` `TotalTime` as the process-level cross-check.

Two profiles must be measured separately (spec edge case 2):
- **Cold disk cache**: `adb shell pm clear app.lunatv.player` is NOT allowed
  (destroys sources); instead delete only the index cache dir if rooted, or
  measure the first launch after a fresh import.
- **Warm disk cache**: normal relaunch after at least one catalog open.

### 2.2 Playlist-load measurement (`LunaDiagnostics` tag)

Instrumentation: `Diagnostics.event(INDEX_START/INDEX_DONE, ELAPSED_MS)`
(`CatalogReader.kt:180, 203–204`), tag `LunaDiagnostics` (`Diagnostics.kt:32`).
`Diagnostics.enabled` is off by default and toggled in-app
(Settings → Diagnostics; collector at `LunaApplication.kt:209`). Enable it
**only for the measurement window**, then disable again (README guidance).

```bash
adb logcat -c
adb logcat -s LunaDiagnostics &
# In-app: open TV section → select the source playlist → wait for the list
```

Record the `INDEX_DONE ENTRIES=… ELAPSED_MS=… READ_MS=… BUILD_MS=…` line
(`READ_MS`/`BUILD_MS` were added by subtask-3-1 for cold-build attribution:
`READ_MS` = paged SQLite reads, `BUILD_MS` = `PlaylistIndex.build` + final
validate; `ELAPSED_MS` keeps its original total semantics). Repeat for:
- **Cold disk cache** (no `.idx` file for the source — verify via
  `adb shell run-as app.lunatv.player ls cache/channel-index` on a debuggable
  build, or by clearing app storage on a test device): expect `builds` to
  increment and `INDEX_DONE` to appear.
- **Warm cache** (immediately re-select the same source): expect **no**
  `INDEX_DONE` (cache hit path emits no INDEX events) and a much lower
  `lastMs` (§2.3).

### 2.3 Cache stats (`indexStats()`)

`CatalogReader.indexStats()` (`CatalogReader.kt:160`) →
`CatalogIndexCache.Stats(ramHits, diskHits, builds, lastMs)`
(`CatalogIndexCache.kt:30–31`), surfaced in-app at
**Settings → Diagnostics → Memory** (`DiagnosticPages.kt:161`).

Record before/after each scenario:
- After warm re-select: `ramHits` incremented, `lastMs` = RAM-hit latency.
- After cold-disk load: `diskHits` incremented, `lastMs` = restore latency.
- After fresh build: `builds` incremented, `lastMs` = build+write latency.

### 2.4 Regression scenarios (must be re-run post-change)

| Scenario | Steps | Expected marker |
|---|---|---|
| Resume last live | Play a channel → force-stop → relaunch | Playback resumes; **no** second `INDEX_DONE` for a different source (warm-up skipped, `LunaApplication.kt:163`) |
| Background/foreground | Home → return | No crash; `trimMemory` path (`LunaApplication.kt:137–153`) works; list intact |
| Source changed mid-load | Re-import while browsing | `INDEX_FAILED` / catalog refresh, no stale list |

### 2.5 Consolidated device measurement checklist (Phase 4, user-performed)

CI is the sole automated test environment (§5); device measurement is
user-performed because `adb` is blocked in this workspace. Run the five
scenarios below **once for the baseline commit** (`0573af10~1`, pre-task) and
**once for the post-change commit** (this branch HEAD), same TV, same
playlists, same settings, same cache state. Median of ≥5 runs per timing
scenario.

**Preconditions (both runs):**
- [ ] Performance variant installed: `gradle :app:assemblePerformance && gradle :app:installPerformance`
- [ ] Diagnostics toggled ON in-app (Settings → Diagnostics) for the measurement window only; OFF afterwards
- [ ] `adb logcat -c` before each scenario; no debugger attached

**Scenario A — Cold start, warm disk cache** (§2.1):
- [ ] `adb shell am force-stop app.lunatv.player` → `adb logcat -s LunaStartup &` → `adb shell am start -W app.lunatv.player/.MainActivity`
- [ ] Wait until the channel list is visible; record `CHANNELS_READY ELAPSED_MS=… ROWS=…` and `am start -W` `TotalTime`
- [ ] Repeat ≥5× after force-stop; record median
- [ ] Expected marker: `CHANNELS_READY` appears exactly once per process

**Scenario B — Cold-disk playlist load (fresh build)** (§2.2):
- [ ] Ensure no `.idx` cache file for the target source (fresh import, or clear app storage on a test device)
- [ ] Open TV section → select the source playlist → wait for the list
- [ ] Record `INDEX_DONE ENTRIES=… ELAPSED_MS=… READ_MS=… BUILD_MS=…`
- [ ] Expected: `builds` incremented in `indexStats()`; `READ_MS`/`BUILD_MS` attribute the cost (this is the data the `CatalogReader.kt`/`PlaylistIndex.kt` go/no-go verdicts are waiting on)

**Scenario C — Warm-cache playlist load** (§2.2/§2.3):
- [ ] Immediately re-select the same source (after force-stop + relaunch for the disk-restore case; without relaunch for the RAM-hit case)
- [ ] Disk restore: expect `diskHits` incremented, `lastMs` = restore latency, **no** `INDEX_DONE` (cache-hit path emits no INDEX events)
- [ ] RAM hit: expect `ramHits` incremented, `lastMs` = RAM-hit latency

**Scenario D — Resume last live** (§2.4):
- [ ] Play a channel → force-stop → relaunch
- [ ] Expected: playback resumes within the 4 s `prepareStartupLive` bound; **no** second `INDEX_DONE` for a different source (warm-up skip, `LunaApplication.kt` "Do not warm a second large index")

**Scenario E — Background/foreground** (§2.4):
- [ ] Home → return to app
- [ ] Expected: no crash; `trimMemory` path works; channel list intact; no new `INDEX_DONE`

### 2.6 Results table (fill during Phase 4)

**Status: PENDING USER MEASUREMENT.** No device numbers exist in this
workspace (`adb` blocked); the table below is the template to fill from the
§2.5 checklist runs. The post-change column may only be filled after the
baseline column is filled from the same device/playlists/settings.

| Metric | Baseline (median of 5) | Post-change | Δ |
|---|---|---|---|
| Cold start `CHANNELS_READY ELAPSED_MS` (warm disk) | _pending user measurement_ | _pending user measurement_ | |
| Cold start `CHANNELS_READY ELAPSED_MS` (cold disk) | _pending user measurement_ | _pending user measurement_ | |
| Playlist `INDEX_DONE ELAPSED_MS` (cold disk / build) | _pending user measurement_ | _pending user measurement_ | |
| Playlist `READ_MS` / `BUILD_MS` (cold build attribution) | n/a (fields added post-change) | _pending user measurement_ | |
| Playlist `lastMs` (disk restore) | _pending user measurement_ | _pending user measurement_ | |
| Playlist `lastMs` (RAM hit) | _pending user measurement_ | _pending user measurement_ | |
| `indexStats()` ramHits/diskHits/builds | _pending user measurement_ | _pending user measurement_ | |
| Resume-live: resumes ≤4 s, no second `INDEX_DONE` | pass/fail | pass/fail | |
| Background/foreground: no crash, list intact | pass/fail | pass/fail | |

---

## 3. Go/no-go verdicts per candidate file

Verdicts are static-analysis decisions; each is confirmed or overridden by the
§2 numbers before Phase 2/3 code changes are accepted.

| File | Verdict | Evidence |
|---|---|---|
| `LunaApplication.kt` | **GO (conditional)** | Lines 156–158 eagerly construct `lanServer`, `liveLogoSettings` (forces DataStore + eager `stateIn`), and `liveLogoVersions` (forces Room build + eager query flow) on the graph-creation path that runs during first composition (`LunaApp.kt:147`). None of the three is read before the first frame: `liveLogoSettings`/`liveLogoVersions` are consumed only by logo composables (`LiveLogo.kt:28–29,62–68`, `LiveProgrammeColumns.kt:53`, `LivePlayerPanels.kt:141`) and `lanServer` only binds when the (default-off) LAN setting is enabled (`LanServerController.kt:33–40`). Deferring these behind the existing `lazy`/`historyScope` pattern is low-risk **provided** the `trimMemory()` `isInitialized()` guards (lines 141–148) stay correct and the warm-up skip invariant (line 162–163) is untouched. Condition: confirm with §2.1 that `CHANNELS_READY` shows headroom attributable to graph init (compare resume-live-on vs. off runs, which differ mainly in the warm-up at lines 160–170). |
| `LunaApp.kt` | **NO-GO (no change)** | No blocking work precedes first render: the only startup work is the timeout-bounded `withTimeoutOrNull(4_000L)` resume attempt (line 176) with an unconditional `finally { startupPending = false }` (line 182); EPG workers are already deferred until after startup resolves (lines 187–193, comment 185–186); `prepareStartupLive` is local-only and returns immediately when resume-live is off (`StartupLive.kt:12–13`). No concrete defect found — per spec, files showing no gain stay untouched. |
| `CatalogIndexCache.kt` | **NO-GO by default; GO only if §2.3 shows cold-build dominance** | The hit path is already optimal: lock-free RAM fast path (line 48), generation-keyed entries, bounded RAM with low-RAM branch (lines 61–71, `LunaApplication.kt:76–77`). The only structural cost is the synchronous disk `write` inside `get` on cold build (line 56) plus directory pruning (lines 159–164); changing it alters durability semantics, so it is justified only if cold-disk `INDEX_DONE`/`lastMs` shows build+write dominating restore. Corrupt-cache fallthrough (line 125) and all `checkActive()` calls (lines 108, 112, 148) are correctness guarantees and must not be touched. |
| `CatalogReader.kt` | **NO-GO by default; GO only if §2.3 shows build (not restore) dominating on a large source** | Per-page `validate()` (lines 188–191 → 141–142) adds ~2 indexed point SELECTs per 1000-row page — small, and it is the generation-validation contract the spec forbids weakening. Page size 1000 (line 190) trades transaction count vs. memory reasonably. `INDEX_DONE ELAPSED_MS` (lines 203–204) already provides the measurement; no instrumentation change needed. Only a page-size or batching change backed by a measured large-source build cost would be a go. |
| `PlaylistIndex.kt` (core) | **NO-GO (no change)** | `build` (lines 179–209) is O(n) with one SHA-256 per seed and a second digest only for duplicates; `restore` (162–177) is O(n) validation; `withGroups` (111–132) short-circuits in the common no-policy case (lines 112, 127). No hotspot evidence in code, and the spec explicitly lists rewriting `PlaylistIndex` as out of scope for a quick refactor. |

### Phase 2 evidence — `LunaApplication.kt` deferral applied (subtask-2-1)

The conditional GO above was implemented: the three eager touches in
`AppGraph.init` (`lanServer`, `liveLogoSettings`, `liveLogoVersions`) were moved
into a `historyScope.launch { delay(3_000); … }` block, following the existing
maintenance-worker deferral pattern. Evidence supporting safety:

- **No consumer reads them before first frame.** `lanServer` is only read by
  `LanImportScreen.kt:28` (settings screen); its constructor
  (`LanServerController.kt:33–40`) merely launches a collector on
  `historyScope` and binds only when the default-off `lanServerEnabled`
  setting is true. `liveLogoSettings`/`liveLogoVersions` are read only by logo
  composables (`LiveLogo.kt:28–29,62–68,103`, `LiveProgrammeColumns.kt:53`,
  `LivePlayerPanels.kt:141`), all of which already handle the initial
  `null`/`emptyMap()` values with placeholder rendering — the `stateIn`
  initial values are unchanged, so a 3 s-later subscription cannot alter
  rendered output, only the moment the eager Room/DataStore collectors start.
- **`trimMemory()` guards unaffected.** The deferred delegates
  (`lanServer`, `liveLogoSettings`, `liveLogoVersions`) are not referenced in
  `trimMemory()`; the four `isInitialized()` guards (artwork, sources,
  catalogReader, epgCache) keep their original initialization timing.
- **Invariants preserved verbatim.** "never start a network import", "Do not
  warm a second large index", and "Never initialize a cache just to discard
  it" comments and the resume-live skip logic are untouched; no new eager work
  was added.
- **Warm-up (lines 160–170) intentionally NOT deferred.** It is the cache-warm
  for the first catalog open and is already guarded by the resume-live skip;
  deferring it further would trade startup time for slower first catalog open
  with no measured evidence justifying that trade (§2.1 comparison of
  resume-live-on vs. off runs remains the confirmation step).

### Phase 2 evidence — `LunaApp.kt` audit: NO change (subtask-2-2)

The NO-GO verdict for `LunaApp.kt` was re-verified line-by-line against the
current file (post subtask-2-1 merge). **No code change was made.** Evidence:

- **No blocking work precedes first render.** The composition body performs
  only object construction (`remember { PlaybackOwner(PlaybackSession(
  Media3Engine(context)), …) }`, lines 150–165 — no I/O), state reads, and
  `collectAsStateWithLifecycle` subscriptions with non-null initial values
  (lines 148, 213–214). A grep for `runBlocking`/`Thread.sleep`/`.get()`/
  `await()` in the file returns zero hits. The first frame renders the
  `startupPending` loading screen (lines 305–308) immediately.
- **The only startup work is timeout-bounded and non-blocking.** The resume
  attempt runs inside `LaunchedEffect` (line 170) — off the composition
  thread — and is wrapped in `withTimeoutOrNull(4_000L)` (line 176) with an
  unconditional `finally { startupPending = false }` (line 182), so the
  loading screen always resolves within 4 s even if `prepareStartupLive`
  stalls. `CancellationException` is rethrown (line 180); all other failures
  fall through to the ordinary TV browser (line 181 comment).
- **`prepareStartupLive` is local-only and short-circuits.**
  (`playback/StartupLive.kt:11–28`): returns `null` immediately when
  `resumeLastLive` is off (line 12) or no last-live exists (line 13); the
  remaining work is DataStore reads, cache-backed `reader.index(source)`, and
  `withGroups` on `Dispatchers.Default`. No network, no guide construction.
- **EPG workers are already deferred.** The second `LaunchedEffect`
  (lines 187–193) returns early while `startupPending` is true and starts
  `warmBindingsWhileStarted`/`refreshWhileStarted` only after the
  resume/ordinary-browser decision resolves — the deferral this subtask would
  otherwise add is already implemented (comment lines 185–186).
- **User-escape hatch preserved.** `BackHandler(enabled = startupPending)
  { startupPending = false }` (line 267) lets the user skip the resume
  attempt; the `startupPending` re-checks inside the effect (lines 171, 173,
  177) make that cancellation safe.

Per the spec rule "files showing no measurable/static gain must be left
untouched", `LunaApp.kt` is unchanged. The startupPending gating, the 4 s
resume-live timeout, and the EPG-worker deferral semantics are therefore
preserved exactly (verification path (a)).

### Summary for Phase 2/3

- **Phase 2**: proceed with `LunaApplication.kt` deferral audit (conditional GO
  above); make **no change** to `LunaApp.kt` and record this document as the
  evidence.
- **Phase 3**: default to **no change** in `CatalogIndexCache.kt`,
  `CatalogReader.kt`, and `PlaylistIndex.kt` unless the §2.3 device numbers
  (cold-build `lastMs`/`INDEX_DONE` vs. restore/hit) demonstrate a specific
  dominant cost; any change must preserve generation validation,
  `ensureActive()` checks, cache bounds, and the low-RAM branch.

### Phase 3 evidence — `CatalogIndexCache.kt` / `CatalogReader.kt` (subtask-3-1)

Phase-1 verdicts for both files were **no-go by default; go only if §2.3
device numbers show a dominant cost**, and the §2.6 results table is still
*pending* (no device measurements exist in this workspace). Per the spec rule
"files showing no measurable/static gain must be left untouched", the
following decisions were made:

**`CatalogIndexCache.kt` — NO change.** Re-verified against the current file:
- The hit path is already optimal: lock-free RAM fast path outside the mutex,
  generation-keyed entries, bounded RAM admission with the low-RAM branch
  (4 MB vs 12 MB chosen at `LunaApplication.kt:76–77`) untouched.
- The only structural cost (synchronous disk `write` inside `get` on cold
  build) cannot be moved without changing durability semantics; phase-1
  explicitly gated that change on §2.3 numbers, which do not exist yet.
- Corrupt-cache fallthrough (`atomic.delete(); null` → fresh build) and all
  `checkActive()` calls (every 128 rows in `read`/`write`) are correctness
  guarantees and were not touched. `CatalogIndexCacheTest.kt` expectations
  (disk restore parity, RAM-hit reuse, corrupt-file rebuild, generation
  mismatch rebuild) are unaffected — the file is byte-identical.

**`CatalogReader.kt` — minimal, behavior-preserving change only.** No
page-size or per-page-`validate()` change was made: the per-page `validate()`
is the generation-validation contract the spec forbids weakening, and the
page size 1000 is a reasonable trade-off without measured evidence. The
applied diff is:
1. `INDEX_DONE` now additionally reports `READ_MS` (paged SQLite reads) and
   `BUILD_MS` (`PlaylistIndex.build` + final validate) alongside the existing
   `ELAPSED_MS` (total, unchanged semantics). This is the §2.3 attribution
   data the go/no-go for this file is waiting on — it converts the pending
   verdict into a measurable one on the next device run. `ELAPSED_MS` keeps
   its exact previous meaning (start → after final validate), so the §2.2
   procedure and any recorded baselines remain comparable.
2. `ArrayList<PlaylistSeed>(source.entries)` pre-sizing: `source.entries` is
   already validated (1..100_000) by `validate()` before `buildIndex` is
   reachable, so this only avoids ArrayList reallocation during the build;
   no behavioral change.
3. Page-size expression hoisted to a single `pageSize`/`limit` local so the
   query limit and the `CatalogUnreadable` size check cannot drift; the
   effective page size remains exactly 1000.

**`Diagnostics.kt` — additive enum extension only.** `READ_MS` and `BUILD_MS`
were appended to `DiagnosticField` (the enum is append-only by convention;
`Diagnostics.event` is a no-op when disabled, and no test or UI iterates the
enum values). No existing field, event, or log format changed.

Verification checklist for this subtask:
- (1) Generation validation still fires before AND after cache get
  (`CatalogReader.kt` `index()`: lines 171/174 — untouched).
- (2) All `ensureActive()`/`checkActive()` calls retained (per-page, per-row,
  in the `PlaylistIndex.build` callback, in cache `read`/`write` — untouched).
- (3) RAM limit and low-RAM branch unchanged (`CatalogIndexCache.kt` not
  modified at all).
- (4) Corrupt-cache fallthrough to fresh build preserved (file unmodified).
- (5) `CatalogIndexCacheTest.kt` / `CatalogReaderTest.kt` expectations not
  contradicted: no test asserts on `INDEX_DONE` field sets or page-size
  internals; the only observable change is two extra diagnostic fields on a
  logger that is disabled by default.

### Phase 3 evidence — `PlaylistIndex.kt` (core): NO change (subtask-3-2)

Decision: **no code change**, per the phase-1 verdict (§ verdict table:
"NO-GO (no change)") and the subtask's default expectation. `git diff` for
`core/src/main/kotlin/app/lunatv/core/PlaylistIndex.kt` is empty — the file
is byte-identical to the pre-phase-3 baseline, so build/restore/combine
parity is trivially preserved (no diff to review).

Evidence re-verified against the current file:

- **`build` (lines 179–209)** is algorithmically minimal: one SHA-256
  (`PlaylistIdentity.digest`) per seed, a second digest only for duplicate
  bases, `groupingBy/eachCount` frequency pass, single `mapIndexed` pass for
  rows, `checkCanceled()` every 128 rows. No redundant work found.
- **`restore` (lines 162–177)** is a single O(n) validation + bucket-rebuild
  pass; the per-row `require` checks are the identity/generation contract
  (sourceId, generation, ordinal == index, 64-hex stableId) and must not be
  weakened or reordered away.
- **`withGroups` (lines 111–132)** short-circuits to `this` in the common
  no-policy case (line 112) and when `visible == groups` (line 127); the
  hidden-channel branch already reuses `groupBy` buckets. No hotspot.
- **`PlaylistIdentity.digestParts`** already uses a thread-local scratch
  (with re-entrancy fallback), avoiding per-call MessageDigest allocation —
  the obvious micro-optimization is already in place.
- The spec explicitly forbids rewriting `PlaylistIndex` in a quick refactor,
  and no §2.3 device numbers exist yet to justify any change. The
  `BUILD_MS` attribution added by subtask-3-1 (`CatalogReader.kt`
  `INDEX_DONE`) is the measurement that would convert this pending verdict
  into a measurable one on the next device run.

Verification for this subtask: verification path (a) — PlaylistIndex.kt
unchanged, decision recorded here in BENCHMARKS.md. No core tests affected
(no diff).

---

## 4. Static regression guard (subtask-4-1)

Final static audit of the full task diff (`0573af10~1..HEAD`, i.e. everything
changed across Phases 1–3: `LunaApplication.kt`, `CatalogReader.kt`,
`Diagnostics.kt`, plus this document). All checks below are static (no local
build possible per the workspace constraint); the guard command and its
expected thresholds are recorded verbatim for reproducibility.

### 4.1 Guard command and results

```bash
git diff --exit-code -- app/schemas && echo SCHEMA_OK && \
grep -c 'ensureActive\|checkActive' app/src/main/kotlin/app/lunatv/player/data/CatalogIndexCache.kt && \
grep -c 'CatalogChanged' app/src/main/kotlin/app/lunatv/player/data/CatalogReader.kt && \
grep -c 'Never initialize a cache just to discard it\|Do not warm a second large index' app/src/main/kotlin/app/lunatv/player/LunaApplication.kt
```

| Check | Expected | Result |
|---|---|---|
| `git diff --exit-code -- app/schemas` | exit 0, `SCHEMA_OK` printed | **PASS** — `SCHEMA_OK` printed; `app/schemas` byte-identical (no Room schema change; no migration needed) |
| `ensureActive`/`checkActive` count in `CatalogIndexCache.kt` | ≥ 6 | **PASS** — 10 (identical to pre-task baseline: 10) |
| `CatalogChanged` count in `CatalogReader.kt` | ≥ 2 | **PASS** — 33 (identical to pre-task baseline: 33) |
| Invariant comments in `LunaApplication.kt` | ≥ 2 | **PASS** — 2 ("Never initialize a cache just to discard it", "Do not warm a second large index"; both present at baseline and HEAD) |

### 4.2 No Room schema changes

`git diff --exit-code -- app/schemas` exits 0: the exported Room schema JSON
(`app/schemas/app.lunatv.player.data.LunaDatabase`) is untouched. No entity,
DAO signature, or database version change was made anywhere in the task diff,
so no migration is required and stored data remains compatible.

### 4.3 No new network surface at startup

- The full task diff contains **zero** added lines matching
  `http|retrofit|okhttp|socket|URL(|.url` — no new network client, endpoint,
  or URL construction was introduced.
- The only startup-path change (`LunaApplication.kt` init) *moves* three
  existing lazy touches (`lanServer`, `liveLogoSettings`, `liveLogoVersions`)
  from eager graph-creation time into the existing
  `historyScope.launch { delay(3_000); … }` maintenance-worker pattern. This
  strictly **reduces** startup-time surface: `lanServer` still binds only when
  the default-off `lanServerEnabled` setting is true, and no new collector,
  flow, or worker was added.
- The warm-up block still runs `catalogReader.index(it)` on local data only,
  guarded by the resume-live skip ("Do not warm a second large index") —
  "never start a network import" comment and logic untouched.
- `CatalogReader.kt` changes are diagnostic-field additions
  (`READ_MS`/`BUILD_MS`) and a hoisted page-size local; no I/O target changed.

### 4.4 No weakened validation or cancellation

- **Generation validation**: `CatalogReader.index()` still validates the
  generation *before* (line 171) and *after* (line 174) the cache get, and
  `buildIndex` still re-runs `validate(source.sourceId, source.generation)`
  inside every page transaction and once after `PlaylistIndex.build`. The
  `CatalogChanged` grep count is unchanged (33 → 33), proving no validation
  branch was removed or reordered.
- **Cancellation**: every `ensureActive()` (per page, per row, in the
  `PlaylistIndex.build` callback) and `checkActive()` (every 128 rows in
  `CatalogIndexCache.read`/`write`) is retained; counts match the pre-task
  baseline exactly (10 in `CatalogIndexCache.kt`, unchanged file).
  `CancellationException` rethrow paths in `CatalogReader.index` and
  `LunaApplication` workers are untouched.
- **Cache bounds**: RAM admission limits (4 MB low-RAM vs 12 MB) and the
  3-entry cap in `CatalogIndexCache.kt` are unchanged (file byte-identical).
- **Ordinal integrity**: the `row.ordinal != offset + index → CatalogChanged`
  check and the `rows.size != limit → CatalogUnreadable` check are preserved;
  the hoisted `limit` local cannot drift from the query limit (both use the
  same expression, still exactly 1000).

### 4.5 Pattern conformance of changed files

- **`LunaApplication.kt`**: the deferral reuses the file's existing
  `historyScope.launch { delay(3_000); … }` maintenance-worker idiom (the
  same pattern already used by five other workers in `init`), keeps the
  explanatory comment style, and adds no new fields, delegates, or scopes.
  `trimMemory()` `isInitialized()` guards are unaffected (the deferred
  delegates are not referenced there).
- **`CatalogReader.kt`**: changes follow the file's existing diagnostic
  idiom (`Diagnostics.event(DiagnosticEvent.INDEX_DONE, DiagnosticField.X to
  …)`); `ELAPSED_MS` keeps its exact previous semantics so recorded §2.2
  baselines remain comparable; no new imports, no dispatcher changes.
- **`Diagnostics.kt`**: `READ_MS`/`BUILD_MS` appended to the end of the
  `DiagnosticField` enum, matching the file's append-only convention; no
  existing field, event, or log format changed; the logger remains a no-op
  when disabled (default off).
- No `println`/`System.out`/`Log.*` debug statements were added anywhere in
  the task diff; no `runBlocking`/`Thread.sleep` introduced.

### 4.6 Verdict

**All regression guards PASS.** The task diff is limited to: one startup
deferral following an existing in-file pattern (`LunaApplication.kt`), one
diagnostic-attribution addition plus two behavior-preserving cleanups
(`CatalogReader.kt`), one additive enum extension (`Diagnostics.kt`), and
this document. No schema change, no new network surface, no weakened
validation/cancellation, no debug leftovers. Device confirmation per §2
(especially the §2.3 `READ_MS`/`BUILD_MS` attribution run) remains the
required acceptance step before any further Phase-3 tuning is attempted.

---

## 5. CI unit tests (subtask-4-2)

CI is the **sole automated test environment** for this task: local build/test
is impossible in this workspace (no gradlew, no gradle on PATH, java blocked,
adb blocked — see the environment note at the top). The workflow
`.github/workflows/ci.yml` (`unit-tests` job) runs
`gradle :core:test :app:testDebugUnitTest --no-daemon --stacktrace`, then
`gradle :app:minifyPerformanceWithR8`, then the committed-Room-schema guard
(`git diff --exit-code -- app/schemas`).

### 5.1 Run status — GREEN

| Item | Value |
|---|---|
| Workflow | Kotlin unit tests (`.github/workflows/ci.yml`) |
| Run | [#851 — https://github.com/ivzaislu/lunatv2/actions/runs/50900960998](https://github.com/ivzaislu/lunatv2/actions/runs/50900960998) |
| Branch / commit | `magestic-ai/004-untitled-task` @ `821f7f0d5b7346d0d76df36a4fbf660ccdd3758c` (subtask-4-1 commit; contains the full Phase 1–3 diff) |
| Trigger | `push` event (workflow runs on every push) |
| Overall conclusion | **success** |
| `ffmpeg-audio` job | success (cache hit; AAR verified) |
| `unit-tests` job | **success** — all steps green |

`unit-tests` job step results (all **success**):

1. Compile and run tests (no APK) — `gradle :core:test :app:testDebugUnitTest` ✅
2. Compile and optimize performance variant (no APK) — `gradle :app:minifyPerformanceWithR8` ✅
3. Verify committed Room schemas — `git diff --exit-code -- app/schemas` + untracked-file check ✅

This confirms, on a real CI runner: all `:core` and `:app` debug unit tests
pass with the Phase 2/3 changes applied (`LunaApplication.kt` deferral,
`CatalogReader.kt` `READ_MS`/`BUILD_MS` attribution, `Diagnostics.kt` enum
extension), the R8 performance variant still compiles, and no Room schema
drift exists — independently corroborating the §4 static guard results.

### 5.2 Re-trigger procedure (for future commits on this branch)

The workflow triggers automatically on every push and PR. To re-run after a
new commit:

```bash
git push origin magestic-ai/004-untitled-task
# then check status (requires a valid GITHUB_TOKEN; the token in this
# workspace is currently invalid, so status was read via the public API):
gh run list --repo ivzaislu/lunatv2 --branch magestic-ai/004-untitled-task --limit 5
# or: https://github.com/ivzaislu/lunatv2/actions/workflows/ci.yml
```

**Acceptance rule:** every commit accepted on this branch must have a green
`unit-tests` run (all three steps above) before it is considered verified.
The run linked in §5.1 is the current acceptance record for the Phase 1–3
diff; any subsequent code change requires a fresh green run.

### 5.3 Device measurement handoff

Device measurement (§2.5 checklist, §2.6 results table) is **user-performed**
and currently **pending** — `adb` is blocked in this workspace. The checklist
in §2.5 is self-contained: it lists the five scenarios (cold start, cold-disk
playlist load, warm-cache playlist load, resume-last-live,
background/foreground), the exact logcat markers to record
(`LunaStartup` `CHANNELS_READY`, `LunaDiagnostics` `INDEX_DONE` with
`ELAPSED_MS`/`READ_MS`/`BUILD_MS`, `indexStats()` counters), and the
expected outcomes per scenario. Fill §2.6 from those runs to complete the
baseline-vs-post-change comparison and convert the conditional Phase-3
verdicts (§3) into final ones.