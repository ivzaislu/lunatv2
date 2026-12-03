# LunaTV IPTV playback

Media3 is the low-level renderer, demuxer and network playback foundation, not our UI. Native Java Views implement the OSD and remote navigation.

## Initial implementation
- Three configurable buffer profiles. Fast: 4–15s buffer, 600ms startup target; balanced: 12–35s, 1200ms; stable: 25–60s, 2500ms. Rebuffer thresholds: 1.5/3/6s. These are configuration targets, not measured switching speeds.
- Five bounded reconnect delays (1/2/4/8/15 seconds). Network failures, selected HTTP codes and behind-live-window errors can retry; permanent HTTP errors are not retried by our outer policy. A 25s connection/buffering watchdog triggers recovery. Media3 also has internal retries.
- Decoder fallback, per-channel HTTP headers, persisted M3U metadata; SQLite v1→v2 migration.
- Custom dark OSD: channel name/number, playback state, channel up/down, pause/play/retry, audio/subtitle selection, buffer profile and guide return. Remote OK opens controls; arrows/channel keys zap when controls are not focused; Back hides controls then returns to list.
- No APK build in CI.

## Known limitations / follow-up
This first controller is for live TV. It recreates the player on tuning and reconnecting; optimizing same-instance zapping and preserving track preferences are next. Buffer profiles need real-device tuning and memory measurement. Live pause is not persistent timeshift. Headers are stored locally in the same database as playlist URLs, not separately encrypted. Stalker create_link resolution, VOD seek/resume, AFR, recording, multiview, diagnostics and EPG in the OSD are not yet implemented. Track and buffer dialogs are native provisional UI. CI unit tests validate policies, not playback or remote rendering on hardware.
