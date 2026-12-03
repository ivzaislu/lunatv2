# LunaTV IPTV playback

Media3 is the low-level renderer, demuxer and network playback foundation, not our UI. Native Java Views implement the OSD and remote navigation.

## Implementation
- Three configurable buffer profiles. Fast: 4–15s buffer, 600ms startup target; balanced: 12–35s, 1200ms; stable: 25–60s, 2500ms. Rebuffer thresholds: 1.5/3/6s. These are configuration targets, not measured switching speeds.
- Optional AUTO buffer mode: starts balanced for each stream, learns repeated recovery and long rebuffer incidents in a bounded in-memory cache, raises the target to stable after two incidents. The new load-control profile is applied only at the next tune or reconnect (no forced interruption of an otherwise working stream). Manual profiles do not learn. No persistence or automatic lowering yet.
- Same ExoPlayer instance for channel switches and normal network reconnection. Each source has its own HTTP factory and unique media ID; a new tune cancels pending recovery from the previous source. Effective buffer configuration changes (including AUTO escalation) and activity lifecycle require rebuilding the player. Decoder reuse is not guaranteed by this.
- Five bounded reconnect delays (1/2/4/8/15 seconds). Network failures, selected HTTP codes and behind-live-window errors can retry; permanent HTTP errors are not retried by our outer policy. A 25s connection/buffering watchdog and 12s frozen playback-position watchdog trigger recovery; 30s of advancing playback resets the retry budget. Media3 also has internal retries.
- Decoder fallback, per-channel HTTP headers, persisted M3U metadata; SQLite v1→v2 migration.
- Custom dark OSD: channel name/number, playback state, channel up/down, pause/play/retry, audio/subtitle selection, buffer profile, stream info and guide return. Remote OK opens controls; arrows/channel keys zap when controls are not focused; Back hides controls then returns to list. Held channel-key repeats are throttled.
- Stream info is an on-demand snapshot: rendered dimensions, reported format frame rate/codec/declared bitrate, buffered duration and reconnect counter. Missing metadata stays unknown. It is not a measurement of current network throughput.
- No APK build in CI.

## Known limitations / follow-up
This controller targets live TV. Hardware decoder behavior, switching latency, frozen video with advancing audio/clock, memory and remote rendering need device testing. Track selection overrides are reset when switching channels; language preferences are not yet persisted. Live pause is not persistent timeshift. Headers are stored locally in the same database as playlist URLs, not separately encrypted. Stalker create_link resolution, VOD seek/resume, AFR, recording, multiview, real-time adaptive buffer and automatic downward adaptation, measured throughput, frame-drop diagnostics and EPG in the OSD are not yet implemented. Track and buffer dialogs are native provisional UI. CI unit tests validate policies, not hardware playback.
