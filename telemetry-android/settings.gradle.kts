pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "DrivingSchoolTelemetry"
include(":core", ":server")
// The Android app needs the Android SDK; server-only builds (Docker, CI) set SKIP_ANDROID=1.
if (System.getenv("SKIP_ANDROID") != "1") include(":app")
