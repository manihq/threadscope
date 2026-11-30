// Android library (AAR). AGP 9 compiles Kotlin with its built-in Kotlin support,
// so the separate org.jetbrains.kotlin.android plugin is intentionally not applied.
plugins {
    id("com.android.library")
}

android {
    compileSdk = libs.version("compileSdk").toInt()
    defaultConfig {
        minSdk = libs.version("minSdk").toInt()
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        // JVM unit tests never touch the Android framework; fail loudly if they do.
        unitTests.isReturnDefaultValues = false
    }
}

configureThreadScopeKotlin()
