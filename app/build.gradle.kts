import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
    id("org.jetbrains.kotlin.plugin.compose")
}
// Robolectric downloads SDK jars at test runtime by default, bypassing Gradle's
// dependency cache. In CI resolve the two SDKs used by Robolectric 4.14.1
// up front through Gradle/Maven Central, then run tests using the local jars.
if (providers.environmentVariable("CI").orNull == "true") {
    val sdkJars = listOf("11-robolectric-6757853-i7", "15-robolectric-12650502-i7").map { version ->
        configurations.detachedConfiguration(
            dependencies.create("org.robolectric:android-all-instrumented:$version")
        ).apply { isTransitive = false }
    }
    val sdkDirectory = layout.buildDirectory.dir("robolectric-sdk")
    val stageSdkJars = tasks.register<org.gradle.api.tasks.Sync>("stageRobolectricSdkJars") {
        sdkJars.forEach { from(it) }
        into(sdkDirectory)
    }
    tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
        dependsOn(stageSdkJars)
        systemProperty("robolectric.dependency.dir", sdkDirectory.get().asFile.absolutePath)
    }
}

// The app consumes our versioned AAR. Native compilation is an explicit CI
// operation, never an Android Studio / app preBuild operation.
val ffmpegAar = rootProject.file("libs/lunatv-ffmpeg-media3-1.5.1-ffmpeg-6.1.4-r1.aar")
val ffmpegChecksum = rootProject.file("libs/${ffmpegAar.name}.sha256")
val verifyFfmpegAudio = tasks.register("verifyFfmpegAudio") {
    inputs.files(ffmpegAar, ffmpegChecksum)
    doLast {
        check(ffmpegAar.isFile && ffmpegChecksum.isFile) {
            "Missing LunaTV FFmpeg AAR or SHA-256. Download the matching ffmpeg-audio CI artifact " +
                "and extract the .aar and .aar.sha256 files to the project libs/ directory. See docs/FFMPEG.md."
        }
        val expected = ffmpegChecksum.readText().trim().substringBefore(' ').lowercase()
        val digest = MessageDigest.getInstance("SHA-256")
        ffmpegAar.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val actual = digest.digest().joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
        check(actual == expected) { "LunaTV FFmpeg AAR checksum mismatch. Download the matching artifact again." }
    }
}
tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(verifyFfmpegAudio) }

android {
    namespace = "app.lunatv.player"
    compileSdk = 35
    defaultConfig {
        // Keep the new app isolated from the existing Java installation during development.
        applicationId = "app.lunatv.player.next"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0-kotlin"
    }
    buildTypes {
        // Release-like local measurements, signed with the same key as debug so
        // Android Studio/adb can install over a local debug build without data loss.
        create("performance") {
            initWith(getByName("release"))
            isDebuggable = false
            isProfileable = true
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            matchingFallbacks += listOf("release")
            versionNameSuffix = "-performance"
        }
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.testLogging {
                events("failed")
                exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
            }
        }
    }
    sourceSets.getByName("test").resources.srcDir("schemas")
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { jvmToolchain(17) }
ksp { arg("room.schemaLocation", "$projectDir/schemas") }
dependencies {
    implementation(files(ffmpegAar))
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-decoder:1.5.1")
    compileOnly("org.checkerframework:checker-qual:3.43.0")
    implementation("androidx.media3:media3-datasource-okhttp:1.5.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation(project(":core"))
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.tv:tv-material:1.0.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}
