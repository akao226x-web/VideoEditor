package com.example.videoeditor

import kotlin.math.sqrt
import kotlin.random.Random

/** What the environment brush adds on each touch: fog, a light, grass, or shapes glued edge to edge. */
internal enum class CgiEnvMode { FOG, LIGHT, GRASS, GLUED }

/**
 * One brush stroke. Every copy it makes goes into a new folder, so the stroke is one object: selecting any
 * copy selects the folder, and moving the folder moves the whole stroke.
 */
internal class CgiEnvStroke private constructor(
    val group: CgiObj,
    private val s: CgiScene,
    private val mode: CgiEnvMode,
    private val kind: CgiKind,
    private val size: Float,
    private val label: String
) {
    private var last: CgiVec? = null
    private var count = 0
    private val rnd = Random(System.nanoTime())

    /** Distance between two copies. Glued shapes use the size, so they touch edge to edge. */
    private fun spacing(): Float {
        val k = when (mode) {
            CgiEnvMode.FOG -> 2f
            CgiEnvMode.LIGHT -> 3f
            CgiEnvMode.GRASS -> 1.2f
            CgiEnvMode.GLUED -> 1f
        }
        return (size * k).coerceAtLeast(0.05f)
    }

    /**
     * Adds copies at a surface point that faces [n]. When the touch moved far since the last copy, the copies
     * between are added too, so a fast stroke leaves no gaps.
     */
    fun dab(p: CgiVec, n: CgiVec) {
        val r = spacing()
        val l = last
        if (l == null) {
            place(p, n)
            return
        }
        val dx = p.x - l.x
        val dy = p.y - l.y
        val dz = p.z - l.z
        val d = sqrt(dx * dx + dy * dy + dz * dz)
        if (d < r) return
        val steps = minOf((d / r).toInt(), MAX_STEPS)
        for (i in 1..steps) {
            val t = i * r / d
            place(CgiVec(l.x + dx * t, l.y + dy * t, l.z + dz * t), n)
        }
    }

    /** Adds one copy at [p], facing [n]. */
    private fun place(p: CgiVec, n: CgiVec) {
        last = p
        count++
        val name = "$label $count"
        val yaw = rnd.nextFloat() * 360f
        val k = size * (0.7f + 0.6f * rnd.nextFloat())
        val o = when (mode) {
            CgiEnvMode.FOG -> CgiObj(
                s.nextId++, name, CgiKind.SMOKE, CgiEdit.defaultMaterial(CgiKind.SMOKE),
                CgiPose(p, CgiVec.ZERO, CgiVec(k * 3f, k * 3f, k * 3f))
            ).also { it.opacity = 0.8f }
            CgiEnvMode.LIGHT -> CgiObj(
                s.nextId++, name, CgiKind.LIGHT, CgiEdit.defaultMaterial(CgiKind.LIGHT),
                CgiPose(CgiVec(p.x, p.y + 1.5f, p.z), CgiVec.ZERO, CgiVec.ONE)
            )
            CgiEnvMode.GRASS -> CgiObj(
                s.nextId++, name, CgiKind.GRASS, CgiEdit.defaultMaterial(CgiKind.GRASS),
                CgiPose(p, CgiScatter.orient(n, yaw), CgiVec(k, k, k))
            )
            // Glued shapes have the same size and no turn, so their edges meet
            CgiEnvMode.GLUED -> CgiObj(
                s.nextId++, name, kind, CgiEdit.defaultMaterial(kind),
                CgiPose(p, CgiScatter.orient(n, 0f), CgiVec(size, size, size))
            )
        }
        o.parent = group.id
        s.objects.add(o)
    }

    companion object {
        /** Most copies one touch can add, so a sudden jump on the screen does not flood the scene. */
        private const val MAX_STEPS = 40

        /** Starts a stroke: a new folder in the scene, which the copies go into. */
        fun start(s: CgiScene, mode: CgiEnvMode, kind: CgiKind, size: Float, label: String): CgiEnvStroke {
            val folders = s.objects.count { it.kind == CgiKind.GROUP && it.name.startsWith("محیط") } + 1
            val g = CgiObj(
                s.nextId++, "محیط $folders", CgiKind.GROUP, CgiEdit.defaultMaterial(CgiKind.GROUP),
                CgiPose(CgiVec.ZERO, CgiVec.ZERO, CgiVec.ONE)
            )
            g.open = true
            s.objects.add(g)
            return CgiEnvStroke(g, s, mode, kind, size, label)
        }
    }
}
