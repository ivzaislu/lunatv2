pluginManagement {
    // KSP's marker POM has intermittently failed to resolve in CI. Use the
    // implementation artifact named in that same POM, with the original version.
    resolutionStrategy {
        eachPlugin {
            if (requested.id.id == "com.google.devtools.ksp" && requested.version != null) {
                useModule("com.google.devtools.ksp:symbol-processing-gradle-plugin:${requested.version}")
            }
        }
    }
    repositories {
        google { content { excludeGroup("com.google.devtools.ksp") } }
        mavenCentral()
        gradlePluginPortal { content { excludeGroup("com.google.devtools.ksp") } }
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "LunaTV"
include(":app")

include(":core")

// Only the dedicated native-library build needs this module.
if (providers.gradleProperty("buildFfmpegLibrary").orNull == "true") {
    include(":ffmpeg-audio")
}
