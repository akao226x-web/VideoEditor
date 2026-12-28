package com.example.videoeditor

import kotlin.math.sqrt
import kotlin.random.Random

/** What the environment brush adds on each touch: fog, a light, grass, or clay: a soft mass with any shape. */
internal enum class CgiEnvMode { FOG, LIGHT, GRASS, GLUED, WATER }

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
    /** Every centre the clay brush touched, in order: the clay's surface is made from them when the stroke ends. */
    private val clay = ArrayList<CgiVec>()
    private var count = 0
    private val rnd = Random(System.nanoTime())

    /** Distance between two copies. Clay copies overlap, so the clay has no gaps. */
    private fun spacing(): Float {
        val k = when (mode) {
            CgiEnvMode.FOG -> 2f
            CgiEnvMode.LIGHT -> 3f
            CgiEnvMode.GRASS -> 1.2f
            CgiEnvMode.GLUED, CgiEnvMode.WATER -> 1f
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
            // While the finger moves, the clay shows as balls of the brush's radius; the mass replaces them at the end
            CgiEnvMode.GLUED, CgiEnvMode.WATER -> {
                clay.add(p)
                CgiObj(
                    s.nextId++, name, CgiKind.SPHERE, CgiEdit.defaultMaterial(CgiKind.SPHERE),
                    CgiPose(p, CgiVec.ZERO, CgiVec(2f * size, 2f * size, 2f * size))
                )
            }
        }
        o.parent = group.id
        s.objects.add(o)
    }

    /**
     * Ends the stroke and returns the item to select. Clay becomes one mass with a surface, and its balls and
     * folder are removed. The other modes keep their folder.
     */
    fun finish(): Int {
        if (mode != CgiEnvMode.GLUED && mode != CgiEnvMode.WATER) return group.id
        val mesh = CgiClay.mesh(clay, size, floor = 0f) ?: return group.id
        s.objects.removeAll { it.id == group.id || it.parent == group.id }
        // Water is clay that is see-through and purple, and it keeps its solid shape until gravity is switched on
        val water = mode == CgiEnvMode.WATER
        val label = if (water) "آب" else "خمیر"
        val count = s.objects.count { it.name.startsWith(label) } + 1
        val o = CgiObj(
            s.nextId++, "$label $count", CgiKind.CUBE,
            if (water) CgiMaterial(0xFF8E5CFF.toInt(), gloss = 0.8f) else CgiEdit.defaultMaterial(CgiKind.CUBE),
            CgiPose(CgiVec.ZERO, CgiVec.ZERO, CgiVec.ONE)
        )
        if (water) {
            o.opacity = 0.6f
            o.water = true
        }
        o.custom = mesh
        s.objects.add(o)
        return o.id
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
