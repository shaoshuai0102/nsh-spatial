package io.nsh.spatial.pico

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Verifies PICO Spatial SDK optical mesh invariants on the JVM:
 * - Top vertices (`+Y`) map to `v = 1.0`, bottom vertices (`-Y`) map to `v = 0.0` (never upside-down!).
 * - Left vertices (`-X`) map to `u = 0.0`, right vertices (`+X`) map to `u = 1.0` (never mirrored!).
 * - Front-center triangles wind CCW toward the viewer at origin `(0, 0, 0)` looking along `-Z` (`+Z` normal).
 */
class SpatialVideoMeshesTest {

    @Test
    fun hemisphere180_hasRightSideUpUvsAndInwardWinding() {
        val geom = SpatialVideoMeshes.build180HemisphereGeometry(radiusMeters = 6f, slices = 16, stacks = 8)
        val stride = 17

        // Top pole (stack=0): y = +6, v = 1.0
        assertEquals(6f, geom.positions[0].y, 1e-4f)
        assertEquals(1f, geom.uvs[0].v, 1e-4f)

        // Bottom pole (stack=8): y = -6, v = 0.0
        val botIdx = 8 * stride
        assertEquals(-6f, geom.positions[botIdx].y, 1e-4f)
        assertEquals(0f, geom.uvs[botIdx].v, 1e-4f)

        // Equator (stack=4): left edge u=0 -> x=-6, center u=0.5 -> z=-6, right edge u=1 -> x=+6
        val eqLeft = 4 * stride
        val eqMid = 4 * stride + 8
        val eqRight = 4 * stride + 16
        assertEquals(-6f, geom.positions[eqLeft].x, 1e-3f)
        assertEquals(0f, geom.uvs[eqLeft].u, 1e-4f)
        assertEquals(-6f, geom.positions[eqMid].z, 1e-3f)
        assertEquals(0.5f, geom.uvs[eqMid].u, 1e-4f)
        assertEquals(0.5f, geom.uvs[eqMid].v, 1e-4f)
        assertEquals(6f, geom.positions[eqRight].x, 1e-3f)
        assertEquals(1f, geom.uvs[eqRight].u, 1e-4f)

        // Center normal points inward (+Z) toward viewer
        assertTrue(geom.normals[eqMid].z > 0.99f)

        // Verify front-center triangle winding produces +Z cross product
        val centerQuadTriBase = (3 * 16 + 7) * 6
        val p0 = geom.positions[geom.indices[centerQuadTriBase]]
        val p1 = geom.positions[geom.indices[centerQuadTriBase + 1]]
        val p2 = geom.positions[geom.indices[centerQuadTriBase + 2]]
        val crossZ = (p1.x - p0.x) * (p2.y - p0.y) - (p1.y - p0.y) * (p2.x - p0.x)
        assertTrue("Expected +Z inward CCW winding, got crossZ=$crossZ", crossZ > 0f)
    }

    @Test
    fun sphere360_mapsCenterForwardAndRightSideUp() {
        val geom = SpatialVideoMeshes.build360SphereGeometry(radiusMeters = 7f, slices = 32, stacks = 16)
        val stride = 33

        // Top = v=1, Bottom = v=0
        assertEquals(7f, geom.positions[0].y, 1e-4f)
        assertEquals(1f, geom.uvs[0].v, 1e-4f)
        assertEquals(-7f, geom.positions[16 * stride].y, 1e-4f)
        assertEquals(0f, geom.uvs[16 * stride].v, 1e-4f)

        // Center u=0.5 faces viewer directly along -Z; u=0.25 is left (-X); u=0.75 is right (+X)
        val eqFront = 8 * stride + 16
        val eqLeft = 8 * stride + 8
        val eqRight = 8 * stride + 24
        assertEquals(-7f, geom.positions[eqFront].z, 1e-3f)
        assertTrue(geom.normals[eqFront].z > 0.99f)
        assertEquals(-7f, geom.positions[eqLeft].x, 1e-3f)
        assertEquals(7f, geom.positions[eqRight].x, 1e-3f)
    }

    @Test
    fun curvedAndFlatCinema_hasRightSideUpUvsAndSmoothCurvature() {
        val curved = SpatialVideoMeshes.buildCurvedCinemaGeometry(
            widthMeters = 5.4f,
            heightMeters = 3.0f,
            distanceMeters = 3.2f,
            arcRadians = 0.5f,
            columns = 16,
            rows = 4,
        )
        val stride = 17
        // Top-left: y = +1.5, u = 0, v = 1
        assertEquals(1.5f, curved.positions[0].y, 1e-4f)
        assertEquals(0f, curved.uvs[0].u, 1e-4f)
        assertEquals(1f, curved.uvs[0].v, 1e-4f)
        // Bottom-right: y = -1.5, u = 1, v = 0
        val br = 4 * stride + 16
        assertEquals(-1.5f, curved.positions[br].y, 1e-4f)
        assertEquals(1f, curved.uvs[br].u, 1e-4f)
        assertEquals(0f, curved.uvs[br].v, 1e-4f)
        // Center sits at z = -3.2, curved edges wrap closer (> -3.2)
        val center = 2 * stride + 8
        assertEquals(-3.2f, curved.positions[center].z, 1e-4f)
        assertTrue(curved.positions[2 * stride].z > -3.2f)

        // Flat screen (arcRadians = 0f) has constant z = -3.2
        val flat = SpatialVideoMeshes.buildCurvedCinemaGeometry(
            widthMeters = 5.0f,
            heightMeters = 2.8f,
            distanceMeters = 3.2f,
            arcRadians = 0f,
            columns = 8,
            rows = 2,
        )
        for (p in flat.positions) {
            assertTrue("Expected flat z=-3.2, got ${p.z}", abs(p.z + 3.2f) < 1e-4f)
        }
    }
}
