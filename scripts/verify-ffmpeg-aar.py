"""Fail the library build if an ABI, upstream Java wrapper or notice is absent."""
import io
import sys
import zipfile

abis = ("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
with zipfile.ZipFile(sys.argv[1]) as aar:
    names = set(aar.namelist())
    for abi in abis:
        with aar.open(f"jni/{abi}/libffmpegJNI.so") as lib:
            assert lib.read(4) == b"\x7fELF", f"Not an ELF library: {abi}"
    with zipfile.ZipFile(io.BytesIO(aar.read("classes.jar"))) as classes:
        for cls in ("FfmpegLibrary", "FfmpegAudioDecoder", "FfmpegAudioRenderer", "FfmpegDecoderException"):
            assert f"androidx/media3/decoder/ffmpeg/{cls}.class" in classes.namelist(), cls
        assert "androidx/media3/decoder/ffmpeg/ExperimentalFfmpegVideoRenderer.class" not in classes.namelist()
    for path in ("assets/Media3-LICENSE.txt", "assets/FFmpeg-LGPL-2.1.txt", "assets/FFmpeg-sources.txt", "proguard.txt"):
        assert path in names, path
    assert b"androidx.media3.decoder.ffmpeg" in aar.read("proguard.txt")
print("AAR verified: four JNI ABIs, audio wrappers, notices and consumer keep rules")
