import java.io.FileOutputStream
import java.net.URI

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val nshVersion = libs.versions.nsh.get()
val nshCacheDir = rootProject.layout.projectDirectory.dir(".cache").asFile
val nshExtractDir = File(nshCacheDir, "nsh-cli-$nshVersion")
val nshCliBin = File(nshExtractDir, "nsh/bin/nsh")
val tsxDir = project.layout.projectDirectory.dir("tsx").asFile
val generatedAssetsRoot = project.layout.buildDirectory.dir("generated/nshAssets").get().asFile
val generatedBundleDir = File(generatedAssetsRoot, "nsh")

val buildSampleNshBundle by tasks.registering {
    description = "Downloads nsh v$nshVersion CLI if needed and compiles sample-app/tsx into assets/nsh/bundle.nshc"
    inputs.dir(tsxDir)
    inputs.property("nshVersion", nshVersion)
    outputs.dir(generatedBundleDir)
    doLast {
        if (!nshCliBin.isFile || !nshCliBin.canExecute()) {
            val osArch = System.getProperty("os.arch").lowercase()
            val assetName = if (osArch.contains("aarch64") || osArch.contains("arm64")) {
                "nsh-macos-arm64.tar.gz"
            } else {
                "nsh-macos-x86_64.tar.gz"
            }
            val tarFile = File(nshCacheDir, "$nshVersion-$assetName")
            nshCacheDir.mkdirs()
            if (!tarFile.exists()) {
                val url = "https://github.com/longbridge/nsh/releases/download/v$nshVersion/$assetName"
                logger.lifecycle("Downloading $url ...")
                URI(url).toURL().openStream().use { ins ->
                    FileOutputStream(tarFile).use { out -> ins.copyTo(out) }
                }
            }
            nshExtractDir.mkdirs()
            val proc = ProcessBuilder("tar", "-xzf", tarFile.absolutePath, "-C", nshExtractDir.absolutePath)
                .redirectErrorStream(true)
                .start()
            val outText = proc.inputStream.bufferedReader().readText()
            if (proc.waitFor() != 0) {
                throw GradleException("Failed to extract $tarFile: $outText")
            }
            nshCliBin.setExecutable(true)
        }
        generatedBundleDir.mkdirs()
        val proc = ProcessBuilder(
            nshCliBin.absolutePath,
            "build",
            tsxDir.absolutePath,
            "--release",
            "--out",
            generatedBundleDir.absolutePath,
        )
            .redirectErrorStream(true)
            .start()
        val buildLog = proc.inputStream.bufferedReader().readText()
        if (proc.waitFor() != 0) {
            throw GradleException("nsh build failed:\n$buildLog")
        }
    }
}

tasks.named("preBuild") {
    dependsOn(buildSampleNshBundle)
}

android {
    namespace = "io.nsh.spatial.sample"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.nsh.spatial.sample"
        minSdk = 32
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    sourceSets.getByName("main").assets.srcDir(generatedAssetsRoot)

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

    packaging {
        jniLibs.useLegacyPackaging = true
    }
}

dependencies {
    implementation(project(":nsh-spatial-pico"))
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
}
