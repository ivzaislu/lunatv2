#!/usr/bin/env bash
# Build the official Media3 audio JNI extension, using fixed upstream commits.
# No GPL/nonfree codecs, executables, network demuxers or video decoders.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
: "${SDK:?Set ANDROID_SDK_ROOT or ANDROID_HOME}"
NDK="$SDK/ndk/26.1.10909125"
CMAKE="$SDK/cmake/3.22.1/bin/cmake"
NINJA="$SDK/cmake/3.22.1/bin/ninja"
test -d "$NDK" && test -x "$CMAKE" && test -x "$NINJA" || {
  echo "Install NDK 26.1.10909125 and CMake 3.22.1 via sdkmanager." >&2; exit 1;
}
case "$(uname -s)-$(uname -m)" in
  Linux-x86_64) HOST=linux-x86_64 ;;
  Darwin-x86_64|Darwin-arm64) HOST=darwin-x86_64 ;;
  *) echo "Use a Linux x86_64 or supported macOS Android NDK host." >&2; exit 1 ;;
esac
WORK="$ROOT/.ffmpeg-build"
OUT="$WORK/generated"
MEDIA_COMMIT=76088cd6af7f263aba238b7a48d64bd4f060cb8b
FFMPEG_COMMIT=34277e12e80031c7f89494ba543684bc1dd0be8f
ABIS=(armeabi-v7a arm64-v8a x86 x86_64)
DECODERS=(aac mp3 ac3 eac3 truehd dca vorbis opus flac alac amrnb amrwb pcm_mulaw pcm_alaw)
mkdir -p "$WORK"
KEY="$(cat "$ROOT/scripts/build-ffmpeg.sh" | git hash-object --stdin)"
complete=true
for abi in "${ABIS[@]}"; do test -s "$OUT/jniLibs/$abi/libffmpegJNI.so" || complete=false; done
if [[ "$complete" == true && -f "$OUT/stamp" && "$(cat "$OUT/stamp")" == "$KEY" && -f "$OUT/java/androidx/media3/decoder/ffmpeg/FfmpegLibrary.java" ]]; then
  exit 0
fi
fetch() {
  local url="$1" dir="$2" commit="$3"
  rm -rf "$dir"
  git init -q "$dir"
  git -C "$dir" fetch --depth 1 "$url" "$commit"
  git -C "$dir" checkout --detach FETCH_HEAD
  test "$(git -C "$dir" rev-parse HEAD)" = "$commit"
}
fetch https://github.com/androidx/media.git "$WORK/media3" "$MEDIA_COMMIT"
fetch https://github.com/FFmpeg/FFmpeg.git "$WORK/ffmpeg" "$FFMPEG_COMMIT"
MODULE="$WORK/media3/libraries/decoder_ffmpeg/src/main"
ln -s "$WORK/ffmpeg" "$MODULE/jni/ffmpeg"
# Official build script uses static LGPL archives. PIC is required for JNI.
# Explicitly forbid GPL, version3 and nonfree configurations.
python3 - "$MODULE/jni/build_ffmpeg.sh" <<'PY'
import pathlib, sys
p=pathlib.Path(sys.argv[1])
s=p.read_text()
needle="    --enable-static\n"
assert s.count(needle)==1
p.write_text(s.replace(needle, needle+"    --enable-pic\n    --disable-gpl\n    --disable-version3\n    --disable-nonfree\n"))
PY
bash "$MODULE/jni/build_ffmpeg.sh" "$MODULE" "$NDK" "$HOST" 24 "${DECODERS[@]}"
rm -rf "$OUT"
mkdir -p "$OUT/java/androidx/media3/decoder/ffmpeg" "$OUT/jniLibs" "$OUT/licenses"
# Keep the experimental video renderer out of the application.
for cls in FfmpegAudioDecoder FfmpegAudioRenderer FfmpegDecoderException FfmpegLibrary package-info; do
  cp "$MODULE/java/androidx/media3/decoder/ffmpeg/$cls.java" "$OUT/java/androidx/media3/decoder/ffmpeg/"
done
# Javadoc link in FfmpegLibrary refers to a deliberately excluded class.
sed_script='s/{@link ExperimentalFfmpegVideoRenderer}/the experimental video renderer/g'
python3 - "$OUT/java/androidx/media3/decoder/ffmpeg/FfmpegLibrary.java" <<'PY'
import pathlib, sys
p=pathlib.Path(sys.argv[1]); p.write_text(p.read_text().replace("{@link ExperimentalFfmpegVideoRenderer}", "the experimental video renderer"))
PY
for abi in "${ABIS[@]}"; do
  "$CMAKE" -S "$MODULE/jni" -B "$WORK/cmake-$abi" -G Ninja \
    -DCMAKE_MAKE_PROGRAM="$NINJA" -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$abi" -DANDROID_PLATFORM=android-24 -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release
  "$CMAKE" --build "$WORK/cmake-$abi" --parallel 2
  mkdir -p "$OUT/jniLibs/$abi"
  cp "$WORK/cmake-$abi/libffmpegJNI.so" "$OUT/jniLibs/$abi/"
  "$NDK/toolchains/llvm/prebuilt/$HOST/bin/llvm-strip" --strip-unneeded "$OUT/jniLibs/$abi/libffmpegJNI.so"
done
cp "$WORK/media3/LICENSE" "$OUT/licenses/Media3-LICENSE.txt"
cp "$WORK/ffmpeg/COPYING.LGPLv2.1" "$OUT/licenses/FFmpeg-LGPL-2.1.txt"
printf '%s\n' "$MEDIA_COMMIT $FFMPEG_COMMIT" > "$OUT/licenses/FFmpeg-sources.txt"
printf '%s' "$KEY" > "$OUT/stamp"
