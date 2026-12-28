package com.example.videoeditor

import kotlin.random.Random

/** What the environment brush adds on each touch: an ordinary object, fog, or a light. */
internal enum class CgiEnvMode { OBJECT, FOG, LIGHT }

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

    /** Copies closer than this to the last one are skipped, so a stroke does not pile them up. */
    private fun spacing(): Float {
        val k = when (mode) {
            CgiEnvMode.OBJECT -> 1.2f
            CgiEnvMode.FOG -> 2f
            CgiEnvMode.LIGHT -> 3f
        }
        return (size * k).coerceAtLeast(0.05f)
    }

    /** Adds one copy at a surface point that faces [n], unless the last copy is too close to it. */
    fun dab(p: CgiVec, n: CgiVec) {
        val l = last
        if (l != null) {
            val dx = p.x - l.x
            val dy = p.y - l.y
            val dz = p.z - l.z
            val r = spacing()
            if (dx * dx + dy * dy + dz * dz < r * r) return
        }
        last = p
        count++
        val name = "$label $count"
        val yaw = rnd.nextFloat() * 360f
        val k = size * (0.7f + 0.6f * rnd.nextFloat())
        val o = when (mode) {
            CgiEnvMode.OBJECT -> CgiObj(
                s.nextId++, name, kind, CgiEdit.defaultMaterial(kind),
                CgiPose(p, CgiScatter.orient(n, yaw), CgiVec(k, k, k))
            )
            CgiEnvMode.FOG -> CgiObj(
                s.nextId++, name, CgiKind.SMOKE, CgiEdit.defaultMaterial(CgiKind.SMOKE),
                CgiPose(p, CgiVec.ZERO, CgiVec(k * 3f, k * 3f, k * 3f))
            ).also { it.opacity = 0.8f }
            CgiEnvMode.LIGHT -> CgiObj(
                s.nextId++, name, CgiKind.LIGHT, CgiEdit.defaultMaterial(CgiKind.LIGHT),
                CgiPose(CgiVec(p.x, p.y + 1.5f, p.z), CgiVec.ZERO, CgiVec.ONE)
            )
        }
        o.parent = group.id
        s.objects.add(o)
    }

    companion object {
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
