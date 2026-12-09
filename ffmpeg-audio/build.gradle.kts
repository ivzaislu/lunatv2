plugins {
    id("com.android.library")
}

// Sources and JNI binaries are generated only by scripts/build-ffmpeg.sh.
val generated = rootProject.layout.projectDirectory.dir(".ffmpeg-build/generated")
android {
    namespace = "app.lunatv.ffmpeg"
    compileSdk = 35
    defaultConfig {
        minSdk = 24
        consumerProguardFiles("consumer-rules.pro")
    }
    sourceSets.getByName("main").java.srcDir(generated.dir("java"))
    sourceSets.getByName("main").jniLibs.srcDir(generated.dir("jniLibs"))
    sourceSets.getByName("main").assets.srcDir(generated.dir("licenses"))
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
dependencies {
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-decoder:1.5.1")
    // Match the explicit Java annotation dependencies of Media3 1.5.1 decoder_ffmpeg.
    implementation("androidx.annotation:annotation:1.6.0")
    compileOnly("org.jetbrains.kotlin:kotlin-annotations-jvm:1.9.0")
    compileOnly("org.checkerframework:checker-qual:3.43.0")
}
val verifyNativeInputs = tasks.register("verifyNativeInputs") {
    doLast {
        val root = generated.asFile
        check(root.resolve("java/androidx/media3/decoder/ffmpeg/FfmpegLibrary.java").isFile) {
            "Run bash scripts/build-ffmpeg.sh first."
        }
        listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64").forEach { abi ->
            val binary = root.resolve("jniLibs/$abi/libffmpegJNI.so")
            check(binary.isFile && binary.length() > 0) { "Missing FFmpeg JNI library for $abi" }
        }
    }
}
tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(verifyNativeInputs) }
