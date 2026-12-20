import java.io.FileOutputStream
import java.net.URI
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val nshVersion = libs.versions.nsh.get()
val nshEmbedUrl = "https://github.com/longbridge/nsh/releases/download/v$nshVersion/nsh-embed-android.zip"
val nshEmbedSha256 = "0ca6a19943dd2a2bbde5deb31962554875a0c6e41e157e8a350dc4931d68b888"

val nshCacheDir = rootProject.layout.projectDirectory.dir(".cache").asFile
val nshEmbedZip = File(nshCacheDir, "nsh-embed-android-$nshVersion.zip")
val nshRuntimeJar = project.layout.projectDirectory.file("libs/nsh-runtime-core.jar").asFile
val nshJniDir = project.layout.projectDirectory.dir("src/main/jniLibs").asFile

val customNshAar = providers.gradleProperty("nshAarPath").orNull
    ?.takeIf { it.isNotBlank() }
    ?.let { rootProject.file(it) }

val prepareNshRuntime by tasks.registering {
    description = "Prepares official longbridge/nsh Android runtime (libnsh.so + JNI helpers)"
    inputs.property("runtimeVersion", nshVersion)
    inputs.property("runtimeSha256", nshEmbedSha256)
    inputs.files(listOfNotNull(customNshAar))
    outputs.file(nshRuntimeJar)
    outputs.dir(nshJniDir)
    doLast {
        val extractedAar: File
        if (customNshAar != null) {
            if (!customNshAar.isFile) {
                throw GradleException("Provided nshAarPath does not exist: $customNshAar")
            }
            extractedAar = customNshAar
        } else {
            nshCacheDir.mkdirs()
            if (!nshEmbedZip.exists()) {
                logger.lifecycle("Downloading $nshEmbedUrl ...")
                val download = File(nshCacheDir, "${nshEmbedZip.name}.part")
                try {
                    URI(nshEmbedUrl).toURL().openStream().use { input ->
                        download.outputStream().use { output -> input.copyTo(output) }
                    }
                    Files.move(download.toPath(), nshEmbedZip.toPath())
                } finally {
                    download.delete()
                }
            }
            val actualSha = MessageDigest.getInstance("SHA-256").let { md ->
                nshEmbedZip.inputStream().use { ins ->
                    val buf = ByteArray(8192)
                    while (true) {
                        val n = ins.read(buf)
                        if (n <= 0) break
                        md.update(buf, 0, n)
                    }
                }
                md.digest().joinToString("") { "%02x".format(it) }
            }
            if (!actualSha.equals(nshEmbedSha256, ignoreCase = true)) {
                throw GradleException(
                    "SHA-256 mismatch for nsh-embed-android.zip: expected $nshEmbedSha256, got $actualSha"
                )
            }

            extractedAar = File(nshCacheDir, "nsh-v$nshVersion.aar")
            ZipFile(nshEmbedZip).use { zip ->
                val aarEntry = zip.getEntry("nsh-embed-android/nsh.aar")
                    ?: throw GradleException("nsh.aar not found in nsh-embed-android.zip")
                zip.getInputStream(aarEntry).use { ins ->
                    FileOutputStream(extractedAar).use { out -> ins.copyTo(out) }
                }
            }
        }

        val wantedAbis = setOf("arm64-v8a", "x86_64")
        nshRuntimeJar.parentFile.mkdirs()
        nshJniDir.deleteRecursively()
        ZipFile(extractedAar).use { aar ->
            for (abi in wantedAbis) {
                val soEntry = aar.getEntry("jni/$abi/libnsh.so") ?: continue
                val dest = File(nshJniDir, "$abi/libnsh.so")
                dest.parentFile.mkdirs()
                aar.getInputStream(soEntry).use { ins ->
                    FileOutputStream(dest).use { out -> ins.copyTo(out) }
                }
            }
            val classesEntry = aar.getEntry("classes.jar")
                ?: throw GradleException("classes.jar not found in nsh.aar")
            val rawJar = File(nshCacheDir, "nsh-raw-classes.jar")
            aar.getInputStream(classesEntry).use { ins ->
                FileOutputStream(rawJar).use { out -> ins.copyTo(out) }
            }
            ZipFile(rawJar).use { raw ->
                ZipOutputStream(FileOutputStream(nshRuntimeJar)).use { out ->
                    val entries = raw.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        val name = entry.name
                        if (name == "com/longbridge/nsh/NshView.class" ||
                            name.startsWith("com/longbridge/nsh/NshView$")
                        ) {
                            continue
                        }
                        out.putNextEntry(ZipEntry(name))
                        if (!entry.isDirectory) {
                            raw.getInputStream(entry).use { it.copyTo(out) }
                        }
                        out.closeEntry()
                    }
                }
            }
        }
    }
}

tasks.named("preBuild") {
    dependsOn(prepareNshRuntime)
}

android {
    namespace = "com.longbridge.nsh.compose"
    compileSdk = 35

    defaultConfig {
        minSdk = 28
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

/**
 * Vendor-neutral Jetpack Compose renderer & Android multi-window host model for NSH.
 *
 * Zero `com.pico.*` imports are permitted in this module: `androidx.compose.*` APIs are provided
 * at compile time via `compileOnly` against the Compose artifacts (so downstream apps can supply
 * either standard Google AndroidX Compose on Phone/Android XR or PICO Spatial UI's Compose runtime
 * on PICO OS 6 without duplicate-class conflicts).
 */
dependencies {
    api(project(":nsh-window-android"))
    api(files(nshRuntimeJar) { builtBy(prepareNshRuntime) })
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime)

    // Compile against androidx.compose.* APIs without locking downstream to a single Compose vendor artifact.
    compileOnly(platform(libs.pico.bom))
    compileOnly(libs.pico.ui.foundation)
    compileOnly(libs.pico.ui.platform)
    compileOnly(libs.androidx.activity.compose)

    testImplementation(libs.junit)
    testImplementation(platform(libs.pico.bom))
    testImplementation(libs.pico.ui.foundation)
}

/**
 * Produces a lightweight host-embeddable AAR (`build/outputs/aar/nsh-compose-renderer-embed-release.aar`)
 * without bundled `jni/<abi>/libnsh.so` or `libs/nsh-runtime-core.jar`, for downstream hosts that already
 * supply their own pinned & stripped `nsh.aar` (with `NshView.class` stripped).
 */
tasks.register("packageEmbedReleaseAar") {
    dependsOn("assembleRelease")
    val releaseAar = project.layout.buildDirectory.file("outputs/aar/nsh-compose-renderer-release.aar")
    val embedAar = project.layout.buildDirectory.file("outputs/aar/nsh-compose-renderer-embed-release.aar")
    inputs.file(releaseAar)
    outputs.file(embedAar)
    doLast {
        val src = releaseAar.get().asFile
        val dst = embedAar.get().asFile
        dst.parentFile.mkdirs()
        ZipFile(src).use { zip ->
            ZipOutputStream(FileOutputStream(dst)).use { out ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    val name = entry.name
                    if (name.startsWith("jni/") || name == "libs/nsh-runtime-core.jar") {
                        continue
                    }
                    out.putNextEntry(ZipEntry(name))
                    if (!entry.isDirectory) {
                        zip.getInputStream(entry).use { it.copyTo(out) }
                    }
                    out.closeEntry()
                }
            }
        }
    }
}
