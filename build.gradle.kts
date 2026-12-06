// Root build. Plugins are put on the classpath here (not via plugins{} with versions)
// so the Android Gradle Plugin is only resolved when the :app module is included.
buildscript {
    val jvmOnly = providers.gradleProperty("s25.jvmOnly").orNull == "true"
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:${Versions.KOTLIN}")
        classpath("org.jetbrains.kotlin:kotlin-serialization:${Versions.KOTLIN}")
        if (!jvmOnly) {
            classpath("com.android.tools.build:gradle:${Versions.AGP}")
            classpath("org.jetbrains.kotlin:compose-compiler-gradle-plugin:${Versions.KOTLIN}")
            classpath("com.google.devtools.ksp:symbol-processing-gradle-plugin:${Versions.KSP}")
        }
    }
}

subprojects {
    tasks.withType<Test>().configureEach {
        testLogging {
            events("failed")
            exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        }
    }
}
