package com.example.videoeditor

import com.google.android.filament.Box
import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.IndexBuffer
import com.google.android.filament.LightManager
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.VertexBuffer
import com.google.android.filament.filamat.MaterialBuilder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Stage 1 of the CGI studio on Filament (experimental): a floor, a cube and a sphere,
 * one editable PBR material per object, a sun light and an orbiting camera.
 * Geometry is built on the CPU; materials are compiled at run time with filamat.
 */
object FilamentStage1 {

    private const val MATERIAL_SOURCE = """
material {
    name : "CreativePbr",
    parameters : [
        { type : float4, name : baseColor },
        { type : float, name : roughness },
        { type : float, name : metallic }
    ],
    shadingModel : lit
}
fragment {
    void material(inout MaterialInputs material) {
        prepareMaterial(material);
        material.baseColor = materialParams.baseColor;
        material.roughness = materialParams.roughness;
        material.metallic = materialParams.metallic;
    }
}
"""

    /** A scene object: its geometry, its material instance and its entity. */
    class Piece(val geometry: Geometry, val material: MaterialInstance, val entity: Int)

    class Geometry(val vb: VertexBuffer, val ib: IndexBuffer, val count: Int)

    /** Everything the activity needs to keep alive and to animate. */
    class Stage1Scene(val material: Material, val pieces: List<Piece>, val lights: List<Int>)

    /** Builds the Stage 1 scene into [scene] and returns the handles to keep. [trace] receives progress markers. */
    fun build(engine: Engine, scene: Scene, trace: (String) -> Unit = {}): Stage1Scene {
        trace("START Stage1: material")
        val material = compileMaterial(engine, trace)

        trace("START Stage1: geometry and instances")
        val floor = Piece(
            upload(engine, plane(10f)),
            material.createInstance().also { setLook(it, 0.82f, 0.80f, 0.86f, 1f, 0.85f, 0f) },
            engine.entityManager.create()
        )
        val cube = Piece(
            upload(engine, cube(1f)),
            material.createInstance().also { setLook(it, 0.55f, 0.36f, 1f, 1f, 0.35f, 0.1f) },
            engine.entityManager.create()
        )
        val sphere = Piece(
            upload(engine, sphere(0.5f)),
            material.createInstance().also { setLook(it, 1f, 0.23f, 0.36f, 1f, 0.2f, 0.6f) },
            engine.entityManager.create()
        )

        trace("START Stage1: transforms and renderables")
        place(engine, floor.entity, 0f, 0f, 0f, 1f)
        place(engine, cube.entity, -1.2f, 0.5f, 0f, 1f)
        place(engine, sphere.entity, 1.2f, 0.5f, 0f, 1f)

        renderable(engine, scene, floor, Box(0f, 0f, 0f, 5f, 0.01f, 5f), castShadows = false)
        renderable(engine, scene, cube, Box(0f, 0f, 0f, 0.5f, 0.5f, 0.5f), castShadows = true)
        renderable(engine, scene, sphere, Box(0f, 0f, 0f, 0.5f, 0.5f, 0.5f), castShadows = true)

        trace("START Stage1: lights")
        val sun = engine.entityManager.create()
        LightManager.Builder(LightManager.Type.SUN)
            .color(1f, 0.96f, 0.9f)
            .intensity(110000f)
            .direction(-0.5f, -1f, -0.35f)
            .castShadows(true)
            .build(engine, sun)
        scene.addEntity(sun)

        val fill = engine.entityManager.create()
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(0.7f, 0.75f, 1f)
            .intensity(20000f)
            .direction(0.6f, -0.4f, 0.5f)
            .build(engine, fill)
        scene.addEntity(fill)

        return Stage1Scene(material, listOf(floor, cube, sphere), listOf(sun, fill))
    }

    /**
     * Releases everything [build] created. Entities go first so the renderables stop referencing
     * the buffers and instances, then the buffers, instances and the material.
     */
    fun destroy(engine: Engine, s: Stage1Scene) {
        s.lights.forEach { engine.destroyEntity(it) }
        s.pieces.forEach { engine.destroyEntity(it.entity) }
        s.pieces.forEach { p ->
            engine.destroyVertexBuffer(p.geometry.vb)
            engine.destroyIndexBuffer(p.geometry.ib)
            engine.destroyMaterialInstance(p.material)
        }
        engine.destroyMaterial(s.material)
    }

    /** Slow orbit around the objects; the projection follows the viewport's aspect ratio. */
    fun orbit(camera: Camera, timeNs: Long, aspect: Float) {
        val a = (timeNs / 1_000_000_000.0 * 0.25).toDouble()
        camera.setProjection(45.0, aspect.toDouble(), 0.1, 100.0, Camera.Fov.VERTICAL)
        camera.lookAt(6.0 * cos(a), 3.2, 6.0 * sin(a), 0.0, 0.4, 0.0, 0.0, 1.0, 0.0)
    }

    private fun setLook(mi: MaterialInstance, r: Float, g: Float, b: Float, a: Float, roughness: Float, metallic: Float) {
        mi.setParameter("baseColor", r, g, b, a)
        mi.setParameter("roughness", roughness)
        mi.setParameter("metallic", metallic)
    }

    /**
     * Compiles the Stage 1 material. filamat does not report why a source is rejected, so several
     * build settings are tried in turn; each result is written to [trace], and the first valid one is used.
     */
    private fun compileMaterial(engine: Engine, trace: (String) -> Unit): Material {
        MaterialBuilder.init()
        try {
            val attempts: List<Pair<String, (MaterialBuilder) -> MaterialBuilder>> = listOf(
                "defaults" to { b -> b },
                "mobile-opengl" to { b ->
                    b.platform(MaterialBuilder.Platform.MOBILE).targetApi(MaterialBuilder.TargetApi.OPENGL)
                },
                "mobile-all-apis" to { b ->
                    b.platform(MaterialBuilder.Platform.MOBILE).targetApi(MaterialBuilder.TargetApi.ALL)
                },
                "desktop-opengl" to { b ->
                    b.platform(MaterialBuilder.Platform.DESKTOP).targetApi(MaterialBuilder.TargetApi.OPENGL)
                }
            )
            for ((name, configure) in attempts) {
                val pkg = configure(MaterialBuilder()).material(MATERIAL_SOURCE).build()
                trace("filamat attempt $name: valid=${pkg.isValid}")
                if (pkg.isValid) {
                    val buf = pkg.buffer
                    return Material.Builder().payload(buf, buf.remaining()).build(engine)
                }
            }
            throw IllegalStateException("filamat rejected the Stage 1 material with every setting tried")
        } finally {
            MaterialBuilder.shutdown()
        }
    }

    private fun place(engine: Engine, entity: Int, x: Float, y: Float, z: Float, s: Float) {
        val tm = engine.transformManager
        tm.create(entity)
        // column-major 4x4: uniform scale and translation
        val m = floatArrayOf(s, 0f, 0f, 0f, 0f, s, 0f, 0f, 0f, 0f, s, 0f, x, y, z, 1f)
        tm.setTransform(tm.getInstance(entity), m)
    }

    private fun renderable(engine: Engine, scene: Scene, piece: Piece, bounds: Box, castShadows: Boolean) {
        RenderableManager.Builder(1)
            .boundingBox(bounds)
            .material(0, piece.material)
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, piece.geometry.vb, piece.geometry.ib, 0, piece.geometry.count)
            .castShadows(castShadows)
            .receiveShadows(true)
            .build(engine, piece.entity)
        scene.addEntity(piece.entity)
    }

    // ---- geometry -----------------------------------------------------------------------------

    private class MeshBuilder {
        val pos = ArrayList<FloatArray>()
        val nrm = ArrayList<FloatArray>()
        val idx = ArrayList<Int>()

        fun vertex(p: FloatArray, n: FloatArray): Int {
            pos.add(p)
            nrm.add(n)
            return pos.size - 1
        }

        /** Adds a triangle whose winding faces the vertex normal, so back-face culling keeps it. */
        fun tri(a: Int, b: Int, c: Int) {
            val pa = pos[a]
            val pb = pos[b]
            val pc = pos[c]
            val ux = pb[0] - pa[0]
            val uy = pb[1] - pa[1]
            val uz = pb[2] - pa[2]
            val vx = pc[0] - pa[0]
            val vy = pc[1] - pa[1]
            val vz = pc[2] - pa[2]
            val fx = uy * vz - uz * vy
            val fy = uz * vx - ux * vz
            val fz = ux * vy - uy * vx
            val n = nrm[a]
            if (fx * n[0] + fy * n[1] + fz * n[2] < 0f) {
                idx.add(a); idx.add(c); idx.add(b)
            } else {
                idx.add(a); idx.add(b); idx.add(c)
            }
        }
    }

    private fun plane(size: Float): MeshBuilder {
        val m = MeshBuilder()
        val h = size / 2f
        val up = floatArrayOf(0f, 1f, 0f)
        val a = m.vertex(floatArrayOf(-h, 0f, -h), up)
        val b = m.vertex(floatArrayOf(h, 0f, -h), up)
        val c = m.vertex(floatArrayOf(h, 0f, h), up)
        val d = m.vertex(floatArrayOf(-h, 0f, h), up)
        m.tri(a, b, c)
        m.tri(a, c, d)
        return m
    }

    private fun cube(size: Float): MeshBuilder {
        val m = MeshBuilder()
        val h = size / 2f
        val axes = listOf(
            floatArrayOf(1f, 0f, 0f) to Pair(floatArrayOf(0f, 1f, 0f), floatArrayOf(0f, 0f, 1f)),
            floatArrayOf(-1f, 0f, 0f) to Pair(floatArrayOf(0f, 1f, 0f), floatArrayOf(0f, 0f, 1f)),
            floatArrayOf(0f, 1f, 0f) to Pair(floatArrayOf(1f, 0f, 0f), floatArrayOf(0f, 0f, 1f)),
            floatArrayOf(0f, -1f, 0f) to Pair(floatArrayOf(1f, 0f, 0f), floatArrayOf(0f, 0f, 1f)),
            floatArrayOf(0f, 0f, 1f) to Pair(floatArrayOf(1f, 0f, 0f), floatArrayOf(0f, 1f, 0f)),
            floatArrayOf(0f, 0f, -1f) to Pair(floatArrayOf(1f, 0f, 0f), floatArrayOf(0f, 1f, 0f))
        )
        for ((n, uv) in axes) {
            val (u, v) = uv
            val corners = listOf(-1f to -1f, 1f to -1f, 1f to 1f, -1f to 1f).map { (s, t) ->
                floatArrayOf(
                    n[0] * h + u[0] * s * h + v[0] * t * h,
                    n[1] * h + u[1] * s * h + v[1] * t * h,
                    n[2] * h + u[2] * s * h + v[2] * t * h
                )
            }
            val ids = corners.map { m.vertex(it, n) }
            m.tri(ids[0], ids[1], ids[2])
            m.tri(ids[0], ids[2], ids[3])
        }
        return m
    }

    private fun sphere(radius: Float, stacks: Int = 24, slices: Int = 40): MeshBuilder {
        val m = MeshBuilder()
        val grid = Array(stacks + 1) { IntArray(slices + 1) }
        for (i in 0..stacks) {
            val theta = Math.PI.toFloat() * i / stacks
            for (j in 0..slices) {
                val phi = 2f * Math.PI.toFloat() * j / slices
                val n = floatArrayOf(sin(theta) * cos(phi), cos(theta), sin(theta) * sin(phi))
                val p = floatArrayOf(n[0] * radius, n[1] * radius, n[2] * radius)
                grid[i][j] = m.vertex(p, n)
            }
        }
        for (i in 0 until stacks) for (j in 0 until slices) {
            val a = grid[i][j]
            val b = grid[i][j + 1]
            val c = grid[i + 1][j + 1]
            val d = grid[i + 1][j]
            m.tri(a, b, c)
            m.tri(a, c, d)
        }
        return m
    }

    /** Interleaved position (3 floats) and tangent frame quaternion (4 floats), 28 bytes per vertex. */
    private fun upload(engine: Engine, m: MeshBuilder): Geometry {
        val n = m.pos.size
        val data = ByteBuffer.allocateDirect(n * 28).order(ByteOrder.nativeOrder())
        for (i in 0 until n) {
            val p = m.pos[i]
            data.putFloat(p[0]).putFloat(p[1]).putFloat(p[2])
            val q = tangentFrame(m.nrm[i])
            data.putFloat(q[0]).putFloat(q[1]).putFloat(q[2]).putFloat(q[3])
        }
        data.flip()
        val vb = VertexBuffer.Builder()
            .bufferCount(1)
            .vertexCount(n)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 28)
            .attribute(VertexBuffer.VertexAttribute.TANGENTS, 0, VertexBuffer.AttributeType.FLOAT4, 12, 28)
            .build(engine)
        vb.setBufferAt(engine, 0, data)

        val count = m.idx.size
        val ib = IndexBuffer.Builder()
            .indexCount(count)
            .bufferType(IndexBuffer.Builder.IndexType.UINT)
            .build(engine)
        val indices = ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder())
        for (v in m.idx) indices.putInt(v)
        indices.flip()
        ib.setBuffer(engine, indices.asIntBuffer())
        return Geometry(vb, ib, count)
    }

    /** Quaternion (x, y, z, w) whose rotated Z axis is the normal, with w >= 0. */
    private fun tangentFrame(n: FloatArray): FloatArray {
        val ref = if (abs(n[1]) < 0.9f) floatArrayOf(0f, 1f, 0f) else floatArrayOf(1f, 0f, 0f)
        val t = normalize(cross(ref, n))
        val b = cross(n, t)
        // rotation matrix with columns t, b, n (right-handed because b = n x t)
        val m00 = t[0]; val m01 = b[0]; val m02 = n[0]
        val m10 = t[1]; val m11 = b[1]; val m12 = n[1]
        val m20 = t[2]; val m21 = b[2]; val m22 = n[2]
        val tr = m00 + m11 + m22
        var x: Float
        var y: Float
        var z: Float
        var w: Float
        if (tr > 0f) {
            val s = sqrt(tr + 1f) * 2f
            w = 0.25f * s; x = (m21 - m12) / s; y = (m02 - m20) / s; z = (m10 - m01) / s
        } else if (m00 > m11 && m00 > m22) {
            val s = sqrt(1f + m00 - m11 - m22) * 2f
            w = (m21 - m12) / s; x = 0.25f * s; y = (m01 + m10) / s; z = (m02 + m20) / s
        } else if (m11 > m22) {
            val s = sqrt(1f + m11 - m00 - m22) * 2f
            w = (m02 - m20) / s; x = (m01 + m10) / s; y = 0.25f * s; z = (m12 + m21) / s
        } else {
            val s = sqrt(1f + m22 - m00 - m11) * 2f
            w = (m10 - m01) / s; x = (m02 + m20) / s; y = (m12 + m21) / s; z = 0.25f * s
        }
        if (w < 0f) {
            x = -x; y = -y; z = -z; w = -w
        }
        return floatArrayOf(x, y, z, w)
    }

    private fun cross(a: FloatArray, b: FloatArray): FloatArray = floatArrayOf(
        a[1] * b[2] - a[2] * b[1],
        a[2] * b[0] - a[0] * b[2],
        a[0] * b[1] - a[1] * b[0]
    )

    private fun normalize(v: FloatArray): FloatArray {
        val l = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
        return if (l < 1e-6f) v else floatArrayOf(v[0] / l, v[1] / l, v[2] / l)
    }
}
