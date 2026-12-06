import org.gradle.api.Project
import org.gradle.api.artifacts.dsl.DependencyHandler

/** Shared configuration helpers for pure-Kotlin engine modules. */
fun DependencyHandler.engineTestDeps() {
    add("testImplementation", "junit:junit:${Versions.JUNIT}")
    add("testImplementation", "org.jetbrains.kotlin:kotlin-test-junit:${Versions.KOTLIN}")
}

fun Project.isJvmOnly(): Boolean = providers.gradleProperty("s25.jvmOnly").orNull == "true"
