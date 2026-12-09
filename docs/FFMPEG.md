# FFmpeg audio extension

LunaTV uses the official Media3 1.5.1 audio JNI extension at commit
`76088cd6af7f263aba238b7a48d64bd4f060cb8b` and FFmpeg 6.1.4 at
`34277e12e80031c7f89494ba543684bc1dd0be8f`. These are pinned source revisions,
not a downloaded third-party binary. The upstream Media3 instructions recommend
FFmpeg 6.0; the selected 6.1 patch series must be validated by CI and devices.

## Normal Android Studio builds (Windows, Linux, macOS)

Download the development artifact `ffmpeg-audio-media3-1.5.1-ffmpeg-6.1.4-r1`
from a successful Kotlin unit tests GitHub Actions run. Extract the two
files `lunatv-ffmpeg-media3-1.5.1-ffmpeg-6.1.4-r1.aar` and
`lunatv-ffmpeg-media3-1.5.1-ffmpeg-6.1.4-r1.aar.sha256` into the repository's
`libs/` directory, then sync Gradle. Keep the matching source/relink archive
with the AAR. No Bash, NDK, CMake, or native compilation is required for
ordinary app builds. The AAR is mandatory and its SHA-256 is checked at build
time; a missing or invalid file fails with installation instructions.
The artifact is a development build, not a public release or a permanent
Maven dependency. GitHub Actions artifacts expire; retain a local copy.
The checksum checks file integrity, not an independent signature.

## Rebuild the library only

On Linux x86_64 install Android NDK 26.1.10909125, CMake 3.22.1,
Android SDK 35, JDK 17 and Gradle 8.9; set ANDROID_HOME or ANDROID_SDK_ROOT.
Run `bash scripts/package-ffmpeg-aar.sh`. This compiles the pinned upstream
sources and invokes only `:ffmpeg-audio:assembleRelease`, not APK assembly.
The AAR contains the official audio wrapper classes, JNI libraries for
armeabi-v7a, arm64-v8a, x86 and x86_64, license notices and consumer R8 rules.
The app declares its existing Media3 1.5.1 dependencies explicitly because
a local AAR has no Maven POM. CI caches the versioned artifact keyed by
build inputs, verifies its contents and SHA-256, and uses that same AAR for
unit tests and R8. When changing library sources or configuration, bump the
artifact revision and update the app, CI and documentation together.

The source/relink archive includes exact upstream source snapshots, the
patched build script, license notices and the per-ABI CMake build trees
with JNI object files and recorded link commands. To relink, rebuild
FFmpeg with the same NDK, ABI, API and configuration using a modified
source checkout, then use the recorded JNI link commands with the original
JNI objects and replacement FFmpeg static archives; adjust absolute paths
to the local toolchain and source locations. Replace the corresponding
`jni/<abi>/libffmpegJNI.so` entries in the AAR and regenerate the checksum.
This procedure must be validated before public binary distribution.
No separate ffmpeg process runs on the TV; video remains Android MediaCodec.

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
