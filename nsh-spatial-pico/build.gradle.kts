plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "io.nsh.spatial.pico"
    compileSdk = 35

    defaultConfig {
        minSdk = 32
        consumerProguardFiles("consumer-rules.pro")
    }

    buildFeatures {
        compose = true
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

dependencies {
    api(project(":nsh-compose-renderer"))
    api(platform(libs.pico.bom))
    api(libs.pico.core)
    api(libs.pico.ui.platform)
    api(libs.pico.ui.foundation)
    api(libs.pico.ui.design)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime)
    compileOnly(libs.media3.exoplayer)
    compileOnly(libs.media3.exoplayer.hls)

    testImplementation(libs.junit)
}
