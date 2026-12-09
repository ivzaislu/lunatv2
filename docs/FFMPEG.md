# FFmpeg audio extension

LunaTV uses the official Media3 1.5.1 audio JNI extension at commit
`76088cd6af7f263aba238b7a48d64bd4f060cb8b` and FFmpeg 6.1.4 at
`34277e12e80031c7f89494ba543684bc1dd0be8f`. These are pinned source revisions,
not a downloaded third-party binary. The upstream Media3 instructions recommend
FFmpeg 6.0; the selected 6.1 patch series must be validated by CI and devices.

Install Android NDK 26.1.10909125 and CMake 3.22.1, set ANDROID_HOME or
ANDROID_SDK_ROOT, and run `bash scripts/build-ffmpeg.sh` (Linux x86_64; macOS
path supported but untested). Gradle preBuild requires the same build. Native
outputs and upstream source checkouts are ignored by git. CI caches generated
outputs keyed to the script. No separate ffmpeg process runs on the TV.
The four ABIs are armeabi-v7a, arm64-v8a, x86, x86_64. Video is not decoded
through FFmpeg. Use Android MediaCodec video modes.

## Distribution gate

The Media3 wrapper is Apache-2.0; FFmpeg has separate LGPL obligations. The
script uses the official static-link JNI arrangement with GPL/nonfree/version3
disabled and copies the license notices. This does **not** by itself establish
distribution compliance. Before distributing an APK containing the library,
provide the exact corresponding FFmpeg source/configuration, modifications and
a usable relinking/replacement mechanism (including necessary non-FFmpeg
objects, build instructions and applicable notices), and verify license and
codec patent obligations for intended distribution. Keep the pinned source
and native-build material available. No public binary release is approved by
this change.

## Verification

CI must compile both Java/JNI and minified app. On real 32- and 64-bit Android
TV, verify AC3/EAC3/DTS, stereo downmix (center/surround audible), HDMI AVR
passthrough, PCM, sample rates, channel order, decoder fallback behavior,
channel zapping, seek and A/V sync. Media3 1.5.1 decoder fallback covers codec
initialization, not guaranteed cross-renderer runtime recovery. FFmpeg codec
presence does not guarantee every profile or every device works. Diagnostics
reports the native version; actual selected decoder already comes from
Media3 decoder events. A confirmed audio-renderer or AudioTrack error in automatic mode permits one session-local retry with FFmpeg preferred (AUTO output becomes PCM stereo; explicit PCM/stereo preserved). Manual/system modes and disabled fallback are not overridden. Retry re-resolves the stream and keeps the last confirmed VOD/segment position. Statistics now report the configured sink format, not measured physical HDMI/speaker channels. Device validation remains required.
