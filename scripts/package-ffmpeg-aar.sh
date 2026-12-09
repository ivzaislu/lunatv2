#!/usr/bin/env bash
# Explicit native library build; never called by app preBuild.
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT="$PWD"
WORK="$ROOT/.ffmpeg-build"
DIST="$ROOT/.ffmpeg-dist"
NAME=lunatv-ffmpeg-media3-1.5.1-ffmpeg-6.1.4-r1
# Relinking material requires a complete native build, not only generated outputs.
rm -f "$WORK/generated/stamp"
bash scripts/build-ffmpeg.sh
gradle -PbuildFfmpegLibrary=true :ffmpeg-audio:assembleRelease --no-daemon --stacktrace
mkdir -p "$DIST"
cp ffmpeg-audio/build/outputs/aar/ffmpeg-audio-release.aar "$DIST/$NAME.aar"
python3 scripts/verify-ffmpeg-aar.py "$DIST/$NAME.aar"
(cd "$DIST" && sha256sum "$NAME.aar" > "$NAME.aar.sha256")
# Preserve exact upstream sources, local changes and JNI object/link inputs.
BUNDLE="$(mktemp -d)"
trap 'rm -rf "$BUNDLE"' EXIT
git -C "$WORK/ffmpeg" archive --format=tar.gz --prefix=ffmpeg/ HEAD > "$BUNDLE/ffmpeg-source.tar.gz"
git -C "$WORK/media3" archive --format=tar.gz --prefix=media3/ HEAD LICENSE libraries/decoder_ffmpeg > "$BUNDLE/media3-source.tar.gz"
cp "$WORK/media3/libraries/decoder_ffmpeg/src/main/jni/build_ffmpeg.sh" "$BUNDLE/upstream-build-ffmpeg-patched.sh"
cp scripts/build-ffmpeg.sh scripts/package-ffmpeg-aar.sh scripts/verify-ffmpeg-aar.py docs/FFMPEG.md "$BUNDLE/"
cp -r ffmpeg-audio "$BUNDLE/ffmpeg-audio"
rm -rf "$BUNDLE/ffmpeg-audio/build"
for abi in armeabi-v7a arm64-v8a x86 x86_64; do
    test -n "$(find "$WORK/cmake-$abi" -name '*.o' -print -quit)"
done
tar -czf "$BUNDLE/jni-relink-inputs.tar.gz" -C "$WORK" cmake-armeabi-v7a cmake-arm64-v8a cmake-x86 cmake-x86_64
cp -r "$WORK/generated/licenses" "$BUNDLE/"
tar -czf "$DIST/$NAME-sources-and-relink.tar.gz" -C "$BUNDLE" .
(cd "$DIST" && sha256sum "$NAME-sources-and-relink.tar.gz" > "$NAME-sources-and-relink.tar.gz.sha256")
