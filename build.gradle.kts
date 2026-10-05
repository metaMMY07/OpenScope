// Root build script — plugin versions are pinned (no dynamic "+" versions).
// Version choices are justified in docs/build-setup.md.
plugins {
    id("com.android.application") version "8.12.1" apply false
    id("com.android.library") version "8.12.1" apply false
    id("org.jetbrains.kotlin.android") version "2.2.10" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.10" apply false
}

// Generated Flutter wrappers otherwise ask AGP to download a second NDK/build-tools.
subprojects {
    afterEvaluate {
        extensions.findByType<com.android.build.gradle.LibraryExtension>()?.apply {
            compileSdk = 35
            buildToolsVersion = "35.0.0"
            ndkVersion = "27.0.12077973"
        }
    }
}
