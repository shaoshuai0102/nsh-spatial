plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.longbridge.nsh.window"
    compileSdk = 35

    defaultConfig {
        minSdk = 28
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

/**
 * Pure Android multi-window & stage lifecycle kernel for NSH (`docs/dev/window-model.md`).
 *
 * Mechanical boundary invariant (enforced by `WindowArchitectureBoundaryTest`):
 * - Zero Jetpack Compose plugin or `androidx.compose.*` dependencies;
 * - Zero `com.pico.*` vendor dependencies;
 * - Depends solely on Android SDK, Kotlin stdlib, and `androidx.core:core-ktx` / `androidx.annotation`.
 */
dependencies {
    implementation(libs.androidx.core.ktx)

    testImplementation(libs.junit)
}
