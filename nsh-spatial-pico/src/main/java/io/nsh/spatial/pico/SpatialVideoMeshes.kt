package io.nsh.spatial.pico

import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Procedural optical meshes for Full Space (`Stage`) video projection in PICO Spatial SDK 6.3+.
 *
 * Uses `MeshModel` + `MeshResource.createWithMeshModel` so 180° SBS equirectangular VR videos map
 * strictly onto the front hemisphere (`-90°..+90°` azimuth, `-90°..+90°` elevation) without being
 * stretched 2× around a full 360° sphere, and 2D Cinema videos project onto a gentle IMAX curved screen.
 *
 * Triangle winding is counter-clockwise (CCW) when viewed from the user at origin `(0, 0, 0)`
 * looking forward along `-Z`, so front faces point inward (`+Z`) toward the viewer.
 */
object SpatialVideoMeshes {

    /**
     * Inward-facing 180° front hemisphere centered at origin `(0, 0, 0)`, facing `-Z` (viewer's forward gaze).
     */
    fun create180Hemisphere(
        radiusMeters: Float = 6.0f,
        slices: Int = 72,
        stacks: Int = 48,
    ): MeshResource {
        val positions = ArrayList<Vector3>((slices + 1) * (stacks + 1))
        val normals = ArrayList<Vector3>((slices + 1) * (stacks + 1))
        val uvs = ArrayList<Vector2>((slices + 1) * (stacks + 1))
        val indices = ArrayList<Int>(slices * stacks * 6)

        for (stack in 0..stacks) {
            val v = stack.toFloat() / stacks.toFloat() // 0 (top) .. 1 (bottom)
            val phi = (0.5f - v) * PI.toFloat()        // +pi/2 (top) .. -pi/2 (bottom)
            val cosPhi = cos(phi)
            val sinPhi = sin(phi)

            for (slice in 0..slices) {
                val u = slice.toFloat() / slices.toFloat() // 0 (left) .. 1 (right)
                val theta = (u - 0.5f) * PI.toFloat()      // -pi/2 (left) .. +pi/2 (right)
                val x = radiusMeters * cosPhi * sin(theta)
                val y = radiusMeters * sinPhi
                val z = -radiusMeters * cosPhi * cos(theta)

                positions.add(Vector3(x, y, z))
                normals.add(Vector3(-cosPhi * sin(theta), -sinPhi, cosPhi * cos(theta)))
                uvs.add(Vector2(u, v))
            }
        }

        val stride = slices + 1
        for (stack in 0 until stacks) {
            for (slice in 0 until slices) {
                val i0 = stack * stride + slice       // top-left
                val i1 = i0 + 1                       // top-right
                val i2 = i0 + stride                  // bottom-left
                val i3 = i2 + 1                       // bottom-right
                // CCW front-facing winding toward viewer at origin (+Z normal: (bot-top) x (right-top))
                indices.add(i0); indices.add(i2); indices.add(i1)
                indices.add(i1); indices.add(i2); indices.add(i3)
            }
        }

        val bounds = BoundingBox(
            Vector3(-radiusMeters, -radiusMeters, -radiusMeters),
            Vector3(radiusMeters, radiusMeters, 0.1f),
        )
        val model = MeshModel(
            positions = positions,
            triangleIndices = indices,
            normals = normals,
            uv0 = uvs,
        )
        return MeshResource.createWithMeshModel(model, bounds, "nsh_vr_hemisphere_180")
    }

    /**
     * Gentle curved IMAX cinema screen facing the viewer (`-Z`) at `distanceMeters`.
     */
    fun createCurvedCinemaScreen(
        widthMeters: Float = 4.4f,
        heightMeters: Float = 2.475f,
        distanceMeters: Float = 3.6f,
        arcRadians: Float = 0.42f,
        columns: Int = 48,
    ): MeshResource {
        val positions = ArrayList<Vector3>((columns + 1) * 2)
        val normals = ArrayList<Vector3>((columns + 1) * 2)
        val uvs = ArrayList<Vector2>((columns + 1) * 2)
        val indices = ArrayList<Int>(columns * 6)

        val curvatureRadius = widthMeters / arcRadians.coerceAtLeast(0.05f)
        val centerZ = -distanceMeters + curvatureRadius
        val halfH = heightMeters * 0.5f

        for (row in 0..1) {
            val v = row.toFloat()
            val y = if (row == 0) halfH else -halfH
            for (col in 0..columns) {
                val u = col.toFloat() / columns.toFloat()
                val angle = (u - 0.5f) * arcRadians
                val x = curvatureRadius * sin(angle)
                val z = centerZ - curvatureRadius * cos(angle)
                positions.add(Vector3(x, y, z))
                normals.add(Vector3(-sin(angle), 0f, cos(angle)))
                uvs.add(Vector2(u, v))
            }
        }

        val stride = columns + 1
        for (col in 0 until columns) {
            val top0 = col
            val top1 = col + 1
            val bot0 = stride + col
            val bot1 = stride + col + 1
            // CCW front-facing winding toward viewer at origin (+Z normal)
            indices.add(top0); indices.add(bot0); indices.add(top1)
            indices.add(top1); indices.add(bot0); indices.add(bot1)
        }

        val halfW = widthMeters * 0.6f
        val bounds = BoundingBox(
            Vector3(-halfW, -halfH, -distanceMeters - 1f),
            Vector3(halfW, halfH, 0f),
        )
        val model = MeshModel(
            positions = positions,
            triangleIndices = indices,
            normals = normals,
            uv0 = uvs,
        )
        return MeshResource.createWithMeshModel(model, bounds, "nsh_curved_cinema")
    }
}
