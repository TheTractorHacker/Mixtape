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
        // NewPipeExtractor (stream resolution in the phone code) is published via JitPack.
        maven("https://jitpack.io")
    }
}

rootProject.name = "Mixtape"
// The Windows build runs on a runner with no Android SDK: MIXTAPE_DESKTOP_ONLY leaves the Android modules out.
if (System.getenv("MIXTAPE_DESKTOP_ONLY") == null) {
    include(":app")
    include(":core")
}
include(":desktop")
