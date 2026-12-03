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
