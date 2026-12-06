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

rootProject.name = "S25CameraStudio"

// Pure-Kotlin engine modules: build and test on any JVM, no Android SDK needed.
include(":core:model")
include(":engine:exposure")
include(":engine:color")
include(":engine:imaging")
include(":engine:preset")
include(":engine:director")

// Android application. Skipped with -Ps25.jvmOnly=true (used where the Android SDK
// and Google Maven are unavailable, e.g. restricted sandboxes).
val jvmOnly = providers.gradleProperty("s25.jvmOnly").orNull == "true"
if (!jvmOnly) {
    include(":app")
}
