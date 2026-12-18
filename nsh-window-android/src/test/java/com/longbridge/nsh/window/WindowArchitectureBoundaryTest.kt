package com.longbridge.nsh.window

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Mechanical 4-layer architecture boundary guardrails:
 * 1. `:nsh-window-android` must have ZERO `androidx.compose.` and ZERO `com.pico.` references
 *    (both in `build.gradle.kts` and in `src/main`).
 * 2. `:nsh-compose-renderer` must have ZERO `com.pico.` references in `src/main`.
 * 3. Production sources across `:nsh-window-android`, `:nsh-compose-renderer`, `:nsh-spatial-pico`,
 *    and `packages/nsh-spatial/src` must contain ZERO downstream app private window IDs, brand/package
 *    identifiers (`"detail"`, `"player"`, `"stills"`, `"nassav"`, `"satoing"`), or legacy hardcoded
 *    downstream window dimensions (`620f`, `1240f`, `620`, `1240`).
 */
class WindowArchitectureBoundaryTest {

    private fun resolveRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").canonicalFile
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Could not locate repository root containing settings.gradle.kts")
    }

    @Test
    fun `nsh-window-android has zero Compose and zero PICO dependencies or imports`() {
        val repoRoot = resolveRepoRoot()
        val moduleDir = File(repoRoot, "nsh-window-android")
        val gradleFile = File(moduleDir, "build.gradle.kts")
        assertTrue("Missing nsh-window-android/build.gradle.kts", gradleFile.isFile)

        val gradleViolations = ArrayList<String>()
        gradleFile.readLines().forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) {
                return@forEachIndexed
            }
            if (trimmed.contains("kotlin.compose") ||
                trimmed.contains("androidx.compose") ||
                trimmed.contains("compose = true") ||
                trimmed.contains("com.pico") ||
                trimmed.contains("libs.pico")
            ) {
                gradleViolations.add("nsh-window-android/build.gradle.kts:${idx + 1}: $trimmed")
            }
        }
        assertTrue(
            "Compose or PICO build dependency leaked into :nsh-window-android:\n${gradleViolations.joinToString("\n")}",
            gradleViolations.isEmpty(),
        )

        val srcDir = File(moduleDir, "src/main")
        val codeViolations = ArrayList<String>()
        if (srcDir.isDirectory) {
            srcDir.walkTopDown()
                .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
                .forEach { file ->
                    file.readLines().forEachIndexed { idx, line ->
                        val trimmed = line.trim()
                        if (trimmed.contains("androidx.compose.") || trimmed.contains("com.pico.")) {
                            codeViolations.add("${file.relativeTo(repoRoot).path}:${idx + 1}: $trimmed")
                        }
                    }
                }
        }
        assertTrue(
            "Compose or PICO import leaked into :nsh-window-android:\n${codeViolations.joinToString("\n")}",
            codeViolations.isEmpty(),
        )
    }

    @Test
    fun `nsh-compose-renderer has zero PICO imports`() {
        val repoRoot = resolveRepoRoot()
        val srcDir = File(repoRoot, "nsh-compose-renderer/src/main")
        assertTrue("Missing nsh-compose-renderer/src/main", srcDir.isDirectory)

        val violations = ArrayList<String>()
        srcDir.walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .forEach { file ->
                file.readLines().forEachIndexed { idx, line ->
                    val trimmed = line.trim()
                    if (trimmed.startsWith("import com.pico.") || trimmed.contains("com.pico.spatial")) {
                        violations.add("${file.relativeTo(repoRoot).path}:${idx + 1}: $trimmed")
                    }
                }
            }
        assertTrue(
            "Vendor-specific PICO reference leaked into :nsh-compose-renderer:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun `production sources contain zero downstream app window IDs, brand names, or legacy 620_1240 dimensions`() {
        val repoRoot = resolveRepoRoot()
        val productionRoots = listOf(
            File(repoRoot, "nsh-window-android/src/main"),
            File(repoRoot, "nsh-compose-renderer/src/main"),
            File(repoRoot, "nsh-spatial-pico/src/main"),
            File(repoRoot, "packages/nsh-spatial/src"),
        )
        val sourceExtensions = setOf("kt", "java", "ts", "tsx")

        val forbiddenPatterns = listOf(
            "downstream package/brand identifier (nassav/satoing)" to
                Regex("""(?i)\b(nassav|satoing)\b"""),
            "downstream window ID literal (detail/player/stills)" to
                Regex("""(["'](?:detail|player|stills)["']|nsh:(?:app-)?(?:media-)?window:(?:detail|player|stills)\b)"""),
            "legacy hardcoded downstream window dimension (620/1240)" to
                Regex("""\b(620f|1240f|620|1240)\b"""),
        )

        val violations = ArrayList<String>()
        for (root in productionRoots) {
            if (!root.isDirectory) continue
            root.walkTopDown()
                .filter { it.isFile && it.extension in sourceExtensions }
                .forEach { file ->
                    file.readLines().forEachIndexed { idx, line ->
                        val trimmed = line.trim()
                        for ((reason, regex) in forbiddenPatterns) {
                            if (regex.containsMatchIn(trimmed)) {
                                violations.add("${file.relativeTo(repoRoot).path}:${idx + 1} [$reason]: $trimmed")
                            }
                        }
                    }
                }
        }

        assertTrue(
            "Downstream business hardcoding detected in production sources:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }
}
