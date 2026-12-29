/** Single source of truth for toolchain and library versions. */
object Versions {
    const val KOTLIN = "2.1.21"
    const val AGP = "8.10.1"
    const val KSP = "2.1.21-2.0.2"
    const val COROUTINES = "1.10.2"
    const val SERIALIZATION = "1.8.1"
    const val JUNIT = "4.13.2"

    const val COMPILE_SDK = 36
    const val TARGET_SDK = 35
    const val MIN_SDK = 29

    const val COMPOSE_BOM = "2025.06.01"
    const val ACTIVITY_COMPOSE = "1.10.1"
    const val CORE_KTX = "1.16.0"
    const val LIFECYCLE = "2.9.1"
    const val NAVIGATION = "2.9.0"
    /** 1.6 or higher: from November 2026 phones may refuse camera extensions (the phone's own Night processing) to apps on 1.5. */
    const val CAMERAX = "1.7.0"
    const val ROOM = "2.7.1"
    const val DATASTORE = "1.1.7"
    const val WORK = "2.10.1"
    const val EXIF = "1.4.1"
    const val MLKIT_LABELING = "17.0.9"
    const val MLKIT_LABELING_CUSTOM = "17.0.3"
    const val MLKIT_OBJECTS = "17.0.2"
    const val MLKIT_FACE = "16.1.7"
    const val MLKIT_SELFIE_SEG = "16.0.0-beta6"
    const val MLKIT_GENAI_PROMPT = "1.0.0"
    const val ONNXRUNTIME = "1.23.0"
    const val ZXING = "3.5.3"
    const val ANDROIDX_TEST_EXT = "1.2.1"
    const val ANDROIDX_TEST_RUNNER = "1.6.2"
    const val ESPRESSO = "3.6.1"
    // UI quality suite (JVM screenshots and accessibility audits).
    const val ROBOLECTRIC = "4.16"
    const val ROBORAZZI = "1.50.0"
}
