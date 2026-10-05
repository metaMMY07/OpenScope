pluginManagement {
    val properties = java.util.Properties().apply {
        file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
    }
    val flutterSdk = properties.getProperty("flutter.sdk") ?: System.getenv("FLUTTER_ROOT")
        ?: error("Set flutter.sdk in local.properties, or use scripts/build-local.ps1")
    includeBuild("$flutterSdk/packages/flutter_tools/gradle")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
    repositories {
        google()
        mavenCentral()
        maven("https://storage.googleapis.com/download.flutter.io")
    }
}

rootProject.name = "MediaSearch"

include(":app")
apply(from = file("flutter_detail/.android/include_flutter.groovy"))
