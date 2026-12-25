import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

// Release signing comes from environment variables (CI secrets) or keystore.properties (local).
// Nothing secret is committed to the repository.
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun signingValue(key: String, env: String): String? = keystoreProps.getProperty(key) ?: System.getenv(env)
val releaseStoreFile = signingValue("storeFile", "S25_KEYSTORE_PATH")
val hasReleaseSigning = releaseStoreFile != null && file(releaseStoreFile).exists()

android {
    namespace = "com.s25studio.camera"
    compileSdk = Versions.COMPILE_SDK

    defaultConfig {
        applicationId = "com.s25studio.camera"
        minSdk = Versions.MIN_SDK
        targetSdk = Versions.TARGET_SDK
        versionCode = (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1)
        // Release builds run on the release tag (v0.9.0-preview.N); record it so each photo says which build took it.
        val tag = System.getenv("GITHUB_REF_NAME")?.takeIf { it.startsWith("v") }?.removePrefix("v")
        versionName = tag ?: "0.9.0"
        buildConfigField("String", "BUILD_ID", "\"" + (tag ?: ("0.9.0 build " + (System.getenv("GITHUB_RUN_NUMBER") ?: "local") +
            (System.getenv("GITHUB_SHA")?.take(7)?.let { " ($it)" } ?: ""))) + "\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables { useSupportLibrary = true }
        // Phone-only app: ship just the 64-bit ARM code that phones like the Galaxy S25 run, which keeps
        // the bundled AI runtime from adding a copy per processor type. CI's x86_64 emulator tests set
        // S25_ALL_ABIS=1 to build with every type.
        if (System.getenv("S25_ALL_ABIS") != "1") ndk { abiFilters += "arm64-v8a" }
    }

    signingConfigs {
        // One fixed debug key for every CI build (a new runner otherwise makes a new one each time, so
        // Android refused to update the app in place: the user had to uninstall, losing settings and
        // edits). Debug keys are not secret; the standard "android" password is used on purpose.
        getByName("debug") {
            storeFile = rootProject.file("app/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = signingValue("storePassword", "S25_KEYSTORE_PASSWORD")
                keyAlias = signingValue("keyAlias", "S25_KEY_ALIAS")
                keyPassword = signingValue("keyPassword", "S25_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    androidResources { noCompress += "onnx" }
    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/LICENSE*", "META-INF/NOTICE*")
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
        // Robolectric UI quality suite: real resources, and screenshots written for review.
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.systemProperty("roborazzi.test.record", "true")
            it.systemProperty("roborazzi.record.resizeScale", "0.5")
            it.systemProperty("s25.screenshotDir", layout.buildDirectory.dir("outputs/ui-screenshots").get().asFile.absolutePath)
            it.maxHeapSize = "3g"
        }
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":engine:exposure"))
    implementation(project(":engine:color"))
    implementation(project(":engine:imaging"))
    implementation(project(":engine:preset"))
    implementation(project(":engine:director"))

    implementation("androidx.core:core-ktx:${Versions.CORE_KTX}")
    implementation("androidx.activity:activity-compose:${Versions.ACTIVITY_COMPOSE}")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:${Versions.LIFECYCLE}")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:${Versions.LIFECYCLE}")
    implementation("androidx.lifecycle:lifecycle-process:${Versions.LIFECYCLE}")
    implementation("androidx.navigation:navigation-compose:${Versions.NAVIGATION}")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:${Versions.COROUTINES}")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:${Versions.SERIALIZATION}")

    implementation(platform("androidx.compose:compose-bom:${Versions.COMPOSE_BOM}"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.camera:camera-core:${Versions.CAMERAX}")
    implementation("androidx.camera:camera-camera2:${Versions.CAMERAX}")
    implementation("androidx.camera:camera-lifecycle:${Versions.CAMERAX}")
    implementation("androidx.camera:camera-view:${Versions.CAMERAX}")
    implementation("androidx.camera:camera-extensions:${Versions.CAMERAX}")
    implementation("androidx.concurrent:concurrent-futures-ktx:1.2.0")

    implementation("androidx.room:room-runtime:${Versions.ROOM}")
    implementation("androidx.room:room-ktx:${Versions.ROOM}")
    ksp("androidx.room:room-compiler:${Versions.ROOM}")
    implementation("androidx.datastore:datastore-preferences:${Versions.DATASTORE}")
    implementation("androidx.exifinterface:exifinterface:${Versions.EXIF}")

    // On-device ML (bundled models: no network needed, nothing leaves the device).
    implementation("com.google.mlkit:image-labeling:${Versions.MLKIT_LABELING}")
    implementation("com.google.mlkit:image-labeling-custom:${Versions.MLKIT_LABELING_CUSTOM}")
    implementation("com.google.mlkit:object-detection:${Versions.MLKIT_OBJECTS}")
    implementation("com.google.mlkit:face-detection:${Versions.MLKIT_FACE}")
    implementation("com.google.mlkit:segmentation-selfie:${Versions.MLKIT_SELFIE_SEG}")
    // Gemini Nano through Android's AICore: the model lives in the system, not in this APK.
    implementation("com.google.mlkit:genai-prompt:${Versions.MLKIT_GENAI_PROMPT}")
    // On-device depth and sky models (ONNX, bundled in assets/models).
    implementation("com.microsoft.onnxruntime:onnxruntime-android:${Versions.ONNXRUNTIME}")

    testImplementation("junit:junit:${Versions.JUNIT}")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:${Versions.COROUTINES}")
    testImplementation("org.robolectric:robolectric:${Versions.ROBOLECTRIC}")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:${Versions.ROBORAZZI}")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:${Versions.ROBORAZZI}")
    testImplementation("androidx.test.ext:junit:${Versions.ANDROIDX_TEST_EXT}")
    testImplementation(platform("androidx.compose:compose-bom:${Versions.COMPOSE_BOM}"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:${Versions.ANDROIDX_TEST_EXT}")
    androidTestImplementation("androidx.test:runner:${Versions.ANDROIDX_TEST_RUNNER}")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:${Versions.ESPRESSO}")
    androidTestImplementation(platform("androidx.compose:compose-bom:${Versions.COMPOSE_BOM}"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    // Google Accessibility Test Framework checks on every Compose test action (Compose 1.8+).
    androidTestImplementation("androidx.compose.ui:ui-test-junit4-accessibility")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
