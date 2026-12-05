# Playback review before sources integration

Scope: existing Java live playback, settings, diagnostics and OSD. No new provider clients, archive, mini-server or APK.

## Review and fixes
- Source attempts: reject stale track-dialog selections after channel change/reconnect or player recreation; revalidate track presence and support.
- Recovery: permanent failures stop and clear the source, cancel retry, leave the manual Retry action. Catch synchronous source creation failures; inspect immediate player error after prepare. Do not schedule a retry that was canceled during the state callback.
- Buffer: selecting a different logical profile with unchanged effective configuration does not interrupt a healthy stream.
- Lifecycle: preserve user playback intent on Activity stop/start; current channel restarts rather than resuming an exact live position.
- Remote: clear key bookkeeping after window focus loss and recover missed key-up on the next physical press.

## Verification gates
CI checks compilation and JVM policy tests. Device/emulator playback is not exercised by these tests. Before release, test long HTTP-TS/HLS playback, rapid channel changes including differing request headers, pause/retry during loss of connectivity, unsupported codecs, AFR HDMI mode changes, audio receiver passthrough/PCM, D-pad focus and dialog transitions. Collect first-frame times, dropped-frame event counts, memory and recovery behavior. No APK until authorized.

## Outstanding limitations
Adaptive mode raises buffer at next connection rather than modifying in-flight load control; no measured FPS fallback, no automatic PCM fallback, no persistent timeshift. UI is a provisional native OSD; EPG and archive integration, full settings screen and remapping/reordering are deferred to their scheduled stages. No claims of hardware compatibility until device tests.

## Finite-player functional revision (issue #3, December 2026)

The sections above describe the original live-player review. The later finite-player revision covers VodPlayerActivity (VOD/archive) and DvrPlayerActivity; see ROADMAP for implementation history and CI results. These checks do not confirm hardware playback.

| Action | Required result | Automated coverage / device boundary |
| --- | --- | --- |
| Metadata/archive/file open fails, then Retry or MEDIA_PLAY | Repeat initial loading with fresh availability checks; no duplicate worker while loading | Real Activity/worker/main callbacks, synthetic SQLite and files; provider/device deferred |
| Pause while initial loading is pending | First controller/PIN state already has autoplay=false | Activity media dispatch and controller PIN test; no decoder |
| Choose Restart before metadata finishes | Position remains zero instead of being replaced by stored progress | Activity loading callback test |
| Media3 reports the finite item ended | Completed progress saved; both controller intent and player playWhenReady become false; no automatic next episode | Activity progress writes and fake ExoPlayer snapshot; actual end-of-stream deferred |
| Rewind after end, then Play | Seek back remains paused; completion flag clears and chosen position persists; Play continues from there | VOD/archive/DVR Activity KeyEvents and fake ExoPlayer; real seek latency/format support deferred |
| Seek outside finite bounds | Clamp to [0, duration-1]; keep current play/pause intent | Controller test; real seek accuracy deferred |
| Unknown duration, foreign media identity, nonseekable item or released controller | No seek command | Controller test |
| Activate next episode twice before onStop | Open exactly one new player with source/series/episode identity | Real Activity action and recorded outgoing Intent; destination decoding deferred |
| VPortal has a cached later episode or returns episodes out of order across pages | Query provider; choose the smallest later season/episode only after the scan completes; bounded reads expose More; never autoplay the result | MockWebServer and Activity next-button scenarios; actual provider deferred |
| VPortal successor search fails, returns no successor or completes after stop | Retry remains available on failure; no-next returns focus to Pause; stale UI callback does nothing | Real worker/main queue and Activity lifecycle with synthetic portal data |
| Finish VOD/archive/DVR before Android calls onStop | Save current progress, invalidate requests and suspend player immediately; DVR read lease closes; repeated finish/stop is harmless | Activity exit tests with fake ExoPlayer and real SQLite/file lease; decoder teardown timing deferred |
| Open VOD/archive/DVR/reminders/backup/Multiview from Main | Capture play/pause intent, invalidate TimeShift requests, release Main player and range before launching child; repeated callback cannot launch again | Main Activity handoff tests; recorded Intents, fake ExoPlayer and real retained TimeShift range |
| Catalogue callback or explicit archive-Live result arrives while Main is stopped or only STARTED | Update selection/intent without constructing player; create playback after onResume | Main Activity lifecycle tests for result before and after onStart; no real decoder |
| Return without an explicit Live action, including paused or pending TimeShift | Restore the retained channel with previous play/pause intent in Live; do not resurrect discarded temporary TimeShift buffer | Main Activity cancel/TimeShift tests; real capture/network continuity deferred |
| Returned Live channel is unavailable | Retain previous channel and play/pause intent; report unavailable result without starting a background player | Main Activity result test; actual source removal races deferred |
| Press OK on a channel row without an EPG programme (empty, loading or failed schedule, any time window) | Tune that channel in Live with the existing preview/fullscreen behavior; EPG availability must not block playback | Native KeyEvents in Main Activity and attached grid tests; controller stops at PIN, device/network playback deferred |
| Press OK on a known programme | Current programme opens Live; past/future programme keeps its existing details/archive/reminder route | Grid activation test; no action inferred from an empty time cell |
| Finish Multiview or return selected pane to Live | Deactivate screen and release both controllers before onStop; late Retry/remove/full/media actions cannot recreate a pane | Real Activity actions and fake ExoPlayer; real decoder/audio teardown deferred |
| Stop/restart Multiview | Preserve each pane's play/pause intent and selected identity; only selected pane has audio ownership | Activity lifecycle and Bundle checks; audioActive field checked without sound output |
| Old Multiview channel chooser is activated after return, or catalogue reply arrives after finish | Ignore old dialog/request; fresh chooser still works | Real AlertDialog/ListView and worker/main callback tests |
| Open completed DVR recording twice, then return to library | Launch one identity-only player Intent; retain recording selection and refresh without autoplay | Real library Activity with synthetic completed DVR repository; destination decoding deferred |
| Watch reminder twice or leave while channel lookup is queued | At most one Main Live Intent; reject late result/actions after exit; Main consumes reminder intent but waits for foreground before playback | Reminder Activity callback queue plus Main onNewIntent test; real notification delivery deferred |
| Confirm an old DVR/reminder dialog after stop/start | No operation; only the currently showing dialog from the current screen epoch may submit; fresh confirmation still works | Real AlertDialog buttons/ListView with SQLite cancellation/add checks and blocked worker for old DVR duration choice |
| DVR/reminder list read fails, then recovers | Show read failure; disable actions on retained rows until successful reload; missing rows expose no play/watch/cancel/delete action | Injected SQLite table unavailability and empty-repository Activity tests |
| Notification permission result is duplicated or unsolicited | Ignore result without an outstanding request; never submit a job merely because permission changed | API 35 Robolectric permission grant/denial and Activity callback tests |
| Reminder notification permission is granted while screen is stopped | Clear outstanding request but keep offer pending; do not mark it handled or create a reminder in the background | API 35 request → stop → grant → callback → return test; actual OS permission/exact-alarm screens deferred |
| Return from exact-alarm settings in DVR/reminders | No repeated Settings launch on denial; grant opens fresh confirmation without submitting a job automatically; duplicate pending request is ignored | API 35 AlarmManager capability model, recorded Settings Intent, stop/start and dialog checks; actual Settings UI/device deferred |
| Open Main with a large encrypted live catalogue | Show navigation metadata without per-channel decryption; authenticate chosen playback/archived programme and visible logos only | Synthetic 13,000-row zero-crypto metadata test, fresh playback/logo resolution and archive Activity scenario; device startup time pending |
| Home stop/start or recreated Main | Retain rows/focus for a surviving Activity; reload metadata on recreation and allow OK without EPG | Real Activity lifecycle/recreation tests; Android memory pressure and W2 timing pending |
| Recreate DVR/reminders while notification permission is pending | Save own pending request; await its result without issuing another request; reject duplicate results | API 35 save/destroy/create Activity tests; real Android permission window/callback delivery deferred |
| Grant notification permission while stopped or before the restored screen starts | Defer a fresh confirmation until foreground; DVR preserves manual/EPG route; create no job on grant alone | API 35 lifecycle, dialog and repository assertions; no recorder or notifications run |
| Recreate paged DVR/reminder list or pending notification target | Restore page and selected ID; resolve pending target to its actual page; do not auto-open a player | More than 100 synthetic rows with ListView selection checks on API 28 |
| Leave while DVR open result is queued | Reject old callback and close its read lease so deletion can succeed | Real file lease and lifecycle test |

Media3, physical remote sequences, source credentials/availability, HDMI/AFR and external storage remain stage 6 checks. No APK, ADB or Android Studio run is implied by these automated scenarios.


## Remote regression supplement

| Action | Required result | Coverage |
| --- | --- | --- |
| Hold a remappable key, lose window focus, regain fullscreen and receive multiple repeat events without a fresh DOWN | Reject every repeat and corresponding UP, including after the first event is consumed; next fresh press works | RemotePressState unit tests; physical remote/window focus delivery deferred |
| Hold a key across two guide/player zones and return to the original zone before UP | Once a repeat is rejected, suppress the rest of that hold; do not activate any newly focused control | All region pairs in policy tests; native focus/long OK on device deferred |


## Settings and parental dialog regression supplement

| Action | Required result | Coverage |
| --- | --- | --- |
| Refresh settings, enter child, return or close while an old row click is queued | Only the current rendered row may execute; parent focus is retained | SettingsStack unit and SettingsPanel Robolectric test; physical remote deferred |
| Dismiss PIN/choice dialog and receive an old click, or request another management action while one confirmation is showing | No stale authorization or replacement of current dialog; the new/current confirmation still works | ParentalAccessLifecycleTest; real system focus and input deferred |


## Backup lifecycle supplement

| Action | Required result | Coverage |
| --- | --- | --- |
| Launch a backup picker, receive wrong-scope or unsolicited result, recreate screen while picker is pending | One outstanding request, matching result accepted once, no passwords or document URI in saved state | BackupPickerState and BackupActivityTest; physical SAF deferred |
| Cancel password dialog then deliver old click; open new backup dialog | No obsolete read or restore, new confirmation remains usable | BackupActivityTest; storage provider and Keystore deferred |


## TimeShift session ownership regression

| Action | Required result | Coverage |
| --- | --- | --- |
| Switch Live channel while the TimeShift worker is delayed and request a range with the new token | No old-channel segments returned; only the new buffer becomes readable after it is created | TimeshiftServiceTest with a gated worker and MockWebServer |
| Release a retired range whose segment cannot be deleted while a different session is recording | Retired cleanup error does not change current session state or range; its own cleanup remains retryable | TimeshiftServiceTest with injected filesystem failure; actual disk failure on TV deferred |


## DVR storage failure regression

| Action | Required result | Coverage |
| --- | --- | --- |
| Write valid packets, then hit quota, malformed TS or output write failure | Writer cannot accept more data or publish the earlier tail; partial stays accounted | DvrFilesTest, independent Java filesystem checks |
| Truncate staging file before publication | Refuse rename and keep recording partial | DvrFilesTest; actual device disk exhaustion/crash recovery deferred |


## Final regression index

[FUNCTIONAL_READINESS.md](FUNCTIONAL_READINESS.md) maps all issue #3 requirements to available code/tests and records the remaining device and UX checks. ChannelDrawer now delegates non-player keys to Android instead of blanket interception; two MainPlaybackHandoffTest scenarios exercise drawer ownership of media/CH and pass-through of system keys (not OS dispatch). The approved mapping of Live OK/long OK and the fullscreen channel context route remain open.


## VOD catalogue handoff regression

| Action | Required result | Coverage |
| --- | --- | --- |
| Open a film or episode twice before onStop, then deliver a late catalogue click or Back | One identity-only player Intent; catalogue deactivated before launch; restore page and selected card when returning, without autoplay | VodActivityReturnTest, recorded Intents and Activity lifecycle; actual decoder/resource overlap remains a device check |


## TimeShift confirmation lifecycle

| Action | Required result | Coverage |
| --- | --- | --- |
| Change TimeShift settings, replace or dismiss confirmation, leave screen or retune before confirming | Only a current visible confirmation may reset the session once; old confirmation cannot change settings or reset the new session | MainPlaybackHandoffTest, real dialog callbacks and Activity lifecycle; device buffer/remote behavior deferred |


## Shared recovery regression

| Action | Required result | Coverage |
| --- | --- | --- |
| Pause during fifth scheduled retry and explicitly Play again | No retry while paused; fresh bounded recovery budget after explicit resume, same finite position | PlaybackParentalTransitionsTest, synthetic network errors |
| Deliver cancelled retry after manual retry or suspension | Reject stale runnable, retain current retry ownership, no duplicate resolution | PlaybackParentalTransitionsTest |
| Manual Retry at a current finite position, then Restart | Retry captures current position; Restart selects zero | Fake Media3 and resolver observations |
| Pause while resolver is blocked, then network failure | No automatic retry while paused; explicit Play may recover | Gated resolver test; actual provider and decoder recovery remain device checks |


## Settings page and overlay input regression

| Action | Required result | Coverage |
| --- | --- | --- |
| Start asynchronous settings read, enter child page, return before callback | A prior page visit cannot be revived; ordinary refresh retains current visit | SettingsStackTest, SettingsPanelTest |
| Empty settings page, then rows load or disappear, then close | Focus stays in overlay, transfers to available row, restores backing focus on close | SettingsPanelTest |
| Hold media key in settings, close overlay, deliver repeat/up | No playback change or OSD until fresh press; all player shortcuts share modal blocking | MainPlaybackHandoffTest; physical keys deferred |


## Advanced screen settings regression

| Action | Required result | Coverage |
| --- | --- | --- |
| Replace confirmation or leave settings page before callback | Only current visible dialog in current visit may apply once | AdvancedSettingsDialogTest |
| Disable DVR or reminders, or toggle Multiview after cancellation/close | Stale callback cannot modify shared preferences or restart pane; fresh confirmation works | AdvancedSettingsDialogTest |
| Player shortcut in advanced settings overlay | Shared modal shortcut policy; actual remote and notification delivery remain device checks | Shared DrawerKeyPolicy and Activity dispatch review |


## PIN prompt and backup exit regression

| Action | Required result | Coverage |
| --- | --- | --- |
| Deliver positive or negative callback from a completed playback PIN dialog | No second verification, no revoked grant or cancellation of the new prompt | ParentalAccessLifecycleTest |
| Finish backup while password dialog is visible | Invalidate before onStop; no stale read or document picker, clear input | BackupActivityTest |
| Recreate backup after setting reload-required result | Reissue reload flag; no document URI or password in added saved fields | BackupActivityTest; physical SAF deferred |


## Approved Live OK variant A

| Action | Required result | Coverage |
| --- | --- | --- |
| Short OK in Live grid, then short OK on selected channel | Preview then fullscreen; no tune on down | GuideGridViewTest, MainPlaybackHandoffTest |
| Hold OK in Live grid or drawer | One shared context action without tune; repeats/up cannot activate row or settings | GuideGridViewTest, MainPlaybackHandoffTest |
| Long press without repeat, catalogue change during pending press | Duration fallback on release; replaced selection cannot activate | GuideGridViewTest; physical remote deferred |
