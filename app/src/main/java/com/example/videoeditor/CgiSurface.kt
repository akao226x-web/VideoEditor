package com.example.videoeditor

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

// Surface detail for the CGI items: pictures made by rule (stone, bark, leaves ...), how each item wears
// them, and the soft darkening of hollows and bases. No Android types, so it is tested on the JVM.

/**
 * One tileable picture of [SIZE] x [SIZE] texels with smaller copies for distant surfaces. A texel holds
 * the height of the surface in its top byte and, in red, green and blue, how the item's colour changes there
 * (128 leaves it as it is). A texel whose red, green and blue are all 0 is a pale spot.
 */
internal class CgiPicture(val levels: Array<IntArray>) {
    companion object {
        const val BITS = 8
        const val SIZE = 1 shl BITS
        const val LEVELS = 7
    }
}

/** How the flat picture is laid onto the shape. */
internal enum class CgiMap { BOX, ALONG_X, FACE, BALL, ROUND, RING, LEAF, BLADE, CONE, SHOJI, TORUS }

/** A picture, how it is laid on, texels per unit of length and how strong its relief looks. */
internal class CgiSurfaceSpec(val picture: Int, val map: CgiMap, val density: Float, val bump: Float)

internal object CgiSurface {
    const val NONE = 0
    const val STONE = 1
    const val MARBLE = 2
    const val BRICK = 3
    const val PANEL = 4
    const val BARK = 5
    const val RINGS = 6
    const val LEAF = 7
    const val PETAL = 8
    const val BLADE = 9
    const val NEEDLE = 10
    const val FOLIAGE = 11
    const val GROUND = 12
    const val CRATER = 13
    const val WATER = 14
    const val FLUTE = 15
    const val STRATA = 16
    const val LACQUER = 17
    const val PAPER = 18
    const val TILE = 19
    const val CAP = 20
    const val GILL = 21
    const val FIBRE = 22
    const val FUZZ = 23
    const val GRAIN = 24
    const val METAL = 25
    /** The first number after the pictures made by rule. */
    const val READY = 26
    /** The ready textures the user supplied: [READY] + index. */
    const val READY_COUNT = 9
    /** Textures taken from the gallery share these numbers: [USER] + a free slot. */
    const val USER = READY + READY_COUNT
    const val USER_COUNT = 32
    private const val COUNT = USER + USER_COUNT
    private const val PROCEDURAL = READY

    private val pictures = java.util.concurrent.atomic.AtomicReferenceArray<CgiPicture>(COUNT)
    private val locks = Array(PROCEDURAL) { Any() }
    private var warming = false

    // Textures by key ("r0".."r8" for the ready ones, "u..." for the gallery ones): their number and base level
    private val textureIds = HashMap<String, Int>()
    private val textureBases = HashMap<String, IntArray>()
    private val textureLock = Any()

    /** The picture with number [id], made the first time it is asked for. A texture not loaded yet is stone. */
    fun picture(id: Int): CgiPicture {
        if (id >= PROCEDURAL) return pictures.get(id) ?: picture(STONE)
        pictures.get(id)?.let { return it }
        return synchronized(locks[id]) {
            pictures.get(id) ?: make(id).also { pictures.set(id, it) }
        }
    }

    /** Makes all the pictures on a thread of their own, so the screen does not wait for one the first time. */
    @Synchronized
    fun warm() {
        if (warming) return
        warming = true
        Thread { for (id in 1 until PROCEDURAL) picture(id) }.apply {
            name = "cgi-surfaces"
            isDaemon = true
            priority = Thread.NORM_PRIORITY - 1
        }.start()
    }

    // ---- textures the user chose -------------------------------------------------------------------

    /** How a texture is laid on: a picture per unit of length, with a little relief. */
    private const val TEXTURE_DENSITY = 256f
    private const val TEXTURE_BUMP = 0.9f

    /** The spec for the texture with [key], or null while it is not loaded: the item then keeps its own look. */
    fun textureSpec(key: String?): CgiSurfaceSpec? {
        if (key == null) return null
        val id = synchronized(textureLock) { textureIds[key] } ?: return null
        return CgiSurfaceSpec(id, CgiMap.BOX, TEXTURE_DENSITY, TEXTURE_BUMP)
    }

    /**
     * Puts the texture [key] in place from its base level. A ready texture is given its [fixed] number; a gallery
     * one takes a free slot. Returns false when no slot is free.
     */
    fun putTexture(key: String, base: IntArray, fixed: Int = 0): Boolean {
        require(base.size == CgiPicture.SIZE * CgiPicture.SIZE)
        synchronized(textureLock) {
            val id = fixed.takeIf { it != 0 } ?: textureIds[key] ?: freeSlot() ?: return false
            textureIds[key] = id
            textureBases[key] = base
            pictures.set(id, pictureOf(base))
        }
        return true
    }

    /** Puts ready texture [index] in place, from its pixels as they were given. */
    fun setReady(index: Int, width: Int, height: Int, pixels: IntArray): Boolean =
        index in 0 until READY_COUNT && putTexture("r$index", baseOf(width, height, pixels), READY + index)

    /** Forgets the gallery textures, so a test can fill the slots without leaving them full for the next. */
    internal fun forgetGalleryTextures() = synchronized(textureLock) {
        textureIds.keys.removeAll { it.startsWith("u") }
        textureBases.keys.removeAll { it.startsWith("u") }
    }

    private fun freeSlot(): Int? {
        val used = textureIds.values.toHashSet()
        return (USER until USER + USER_COUNT).firstOrNull { it !in used }
    }

    /** The base level of the texture [key], as a project keeps it. Null for a ready texture or an unknown key. */
    fun textureBase(key: String): IntArray? = synchronized(textureLock) { textureBases[key] }

    /**
     * The base level of a picture of [width] x [height] texels. The square in the middle is kept and folded back on
     * its edges, so the texture repeats without a seam. Each texel averages four points of the square.
     */
    fun baseOf(width: Int, height: Int, pixels: IntArray): IntArray {
        require(width > 0 && height > 0 && pixels.size >= width * height)
        val size = CgiPicture.SIZE
        val side = max(1, min(width, height))
        val left = (width - side) / 2
        val top = (height - side) / 2
        val base = IntArray(size * size)
        for (y in 0 until size) for (x in 0 until size) {
            var r = 0
            var g = 0
            var b = 0
            var lum = 0
            for (sy in 0..1) for (sx in 0..1) {
                val ix = left + min(side - 1, (fold(x, sx, size) * side).toInt())
                val iy = top + min(side - 1, (fold(y, sy, size) * side).toInt())
                val c = pixels[iy * width + ix]
                val cr = (c shr 16) and 255
                val cg = (c shr 8) and 255
                val cb = c and 255
                r += cr
                g += cg
                b += cb
                lum += (cr * 77 + cg * 151 + cb * 28) shr 8
            }
            // The four points are added up, so they are divided by four (and by 255 for the colour)
            val h = (lum / 4).coerceIn(0, 255)
            base[y * size + x] = (h shl 24) or (part(r / 1020f) shl 16) or (part(g / 1020f) shl 8) or part(b / 1020f)
        }
        return base
    }

    /** Where sample [half] of texel [i] is on the square: it runs up to the far edge and back, so both ends meet. */
    private fun fold(i: Int, half: Int, size: Int): Float {
        val t = (i * 2 + half + 0.5f) / size
        return if (t <= 1f) t else 2f - t
    }

    /** A base level as text for a project file (compressed, then base64). */
    fun packBase(base: IntArray): String {
        val bytes = ByteArray(base.size * 4)
        for (i in base.indices) {
            val v = base[i]
            bytes[i * 4] = (v ushr 24).toByte()
            bytes[i * 4 + 1] = (v ushr 16).toByte()
            bytes[i * 4 + 2] = (v ushr 8).toByte()
            bytes[i * 4 + 3] = v.toByte()
        }
        val deflater = java.util.zip.Deflater(9)
        deflater.setInput(bytes)
        deflater.finish()
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16384)
        while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer))
        deflater.end()
        return java.util.Base64.getEncoder().encodeToString(out.toByteArray())
    }

    /** The base level from [packBase] text, or null when the text does not hold a whole picture. */
    fun unpackBase(text: String): IntArray? = runCatching<IntArray?> {
        val raw = java.util.Base64.getDecoder().decode(text)
        val size = CgiPicture.SIZE * CgiPicture.SIZE
        val inflater = java.util.zip.Inflater()
        inflater.setInput(raw)
        val bytes = ByteArray(size * 4)
        var n = 0
        while (n < bytes.size && !inflater.finished()) {
            val k = inflater.inflate(bytes, n, bytes.size - n)
            if (k == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
            n += k
        }
        inflater.end()
        if (n != bytes.size) return@runCatching null
        IntArray(size) { i ->
            ((bytes[i * 4].toInt() and 255) shl 24) or ((bytes[i * 4 + 1].toInt() and 255) shl 16) or
                ((bytes[i * 4 + 2].toInt() and 255) shl 8) or (bytes[i * 4 + 3].toInt() and 255)
        }
    }.getOrNull()

    // ---- what each item wears ----

    private val stone = CgiSurfaceSpec(STONE, CgiMap.BOX, 230f, 1.5f)
    private val pebbleStone = CgiSurfaceSpec(STONE, CgiMap.BOX, 480f, 1.3f)
    private val marble = CgiSurfaceSpec(MARBLE, CgiMap.BALL, 200f, 0.7f)
    private val brick = CgiSurfaceSpec(BRICK, CgiMap.BOX, 256f, 1.5f)
    private val panel = CgiSurfaceSpec(PANEL, CgiMap.FACE, 256f, 1.3f)
    private val bark = CgiSurfaceSpec(BARK, CgiMap.BOX, 420f, 1.6f)
    private val barkAlong = CgiSurfaceSpec(BARK, CgiMap.ALONG_X, 420f, 1.6f)
    private val rings = CgiSurfaceSpec(RINGS, CgiMap.RING, 256f, 0.9f)
    private val leaf = CgiSurfaceSpec(LEAF, CgiMap.LEAF, 256f, 1.0f)
    private val petal = CgiSurfaceSpec(PETAL, CgiMap.LEAF, 256f, 0.6f)
    private val blade = CgiSurfaceSpec(BLADE, CgiMap.BLADE, 256f, 0.8f)
    private val needle = CgiSurfaceSpec(NEEDLE, CgiMap.CONE, 256f, 1.3f)
    private val foliage = CgiSurfaceSpec(FOLIAGE, CgiMap.BOX, 300f, 1.7f)
    private val ground = CgiSurfaceSpec(GROUND, CgiMap.BOX, 160f, 0.9f)
    private val crater = CgiSurfaceSpec(CRATER, CgiMap.BALL, 160f, 1.5f)
    private val water = CgiSurfaceSpec(WATER, CgiMap.BOX, 110f, 1.1f)
    private val flute = CgiSurfaceSpec(FLUTE, CgiMap.ROUND, 256f, 1.4f)
    private val strata = CgiSurfaceSpec(STRATA, CgiMap.ROUND, 256f, 1.3f)
    private val lacquer = CgiSurfaceSpec(LACQUER, CgiMap.BOX, 260f, 0.7f)
    private val lacquerAlong = CgiSurfaceSpec(LACQUER, CgiMap.ALONG_X, 260f, 0.7f)
    private val paper = CgiSurfaceSpec(PAPER, CgiMap.SHOJI, 256f, 0.5f)
    private val tile = CgiSurfaceSpec(TILE, CgiMap.BOX, 520f, 1.5f)
    // Slabs are layered, and the cut blocks of a ruin are marble-like: each stone kind reads differently
    private val slab = CgiSurfaceSpec(STRATA, CgiMap.BOX, 200f, 1.2f)
    private val cutBlock = CgiSurfaceSpec(MARBLE, CgiMap.BOX, 200f, 0.9f)
    private val cap = CgiSurfaceSpec(CAP, CgiMap.BOX, 370f, 0.9f)
    private val gill = CgiSurfaceSpec(GILL, CgiMap.BOX, 370f, 1.4f)
    private val fibre = CgiSurfaceSpec(FIBRE, CgiMap.BOX, 500f, 1.0f)
    private val fuzz = CgiSurfaceSpec(FUZZ, CgiMap.BOX, 700f, 1.2f)
    private val grain = CgiSurfaceSpec(GRAIN, CgiMap.BOX, 300f, 0.7f)
    private val metal = CgiSurfaceSpec(METAL, CgiMap.BOX, 260f, 0.6f)
    private val torusMetal = CgiSurfaceSpec(METAL, CgiMap.TORUS, 256f, 0.8f)
    private val torusMarble = CgiSurfaceSpec(MARBLE, CgiMap.TORUS, 256f, 0.7f)

    /**
     * The surface of one triangle. [painted] triangles keep the user's colours, so they only get a fine
     * grain; [upward] is how much the triangle looks up in the item's own space (-1 to 1) and [height] the
     * height of its middle there.
     */
    fun of(kind: CgiKind, part: Int, material: CgiMaterial, painted: Boolean, upward: Float, height: Float): CgiSurfaceSpec? {
        if (kind == CgiKind.IMPORTED) return if (painted) null else grain
        if (painted) return grain
        val shinyMetal = material.metallic > 0.6f
        return when (kind) {
            CgiKind.CUBE -> if (shinyMetal) metal else panel
            CgiKind.SPHERE -> if (shinyMetal) metal else marble
            CgiKind.PYRAMID -> brick
            // The flat ends are plain stone; the grooves and layers run round the sides
            CgiKind.CYLINDER -> if (abs(upward) > 0.7f) grain else flute
            CgiKind.CONE -> if (upward < -0.7f) grain else strata
            CgiKind.TORUS -> if (shinyMetal) torusMetal else torusMarble
            CgiKind.PLANE -> if (shinyMetal) metal else ground
            CgiKind.WATER -> water
            CgiKind.ROCK -> stone
            CgiKind.SLAB -> slab
            // Broken stone: cut stone for the faces, the ground picture for the moss on the tops
            CgiKind.RUIN_ARCH, CgiKind.RUIN_WELL -> if (part == 2) ground else stone
            CgiKind.RUIN_PILLAR -> if (part == 2) ground else flute
            CgiKind.RUIN_WALL -> if (part == 2) ground else brick
            CgiKind.RUIN_BLOCK -> if (part == 2) ground else cutBlock
            CgiKind.RUIN_PAVING -> if (part == 2) ground else tile
            CgiKind.RUIN_RUBBLE -> pebbleStone
            CgiKind.PEBBLE -> pebbleStone
            CgiKind.MOON -> crater
            CgiKind.TREE -> if (part == 1) bark else petal
            CgiKind.ROUND_TREE -> if (part == 1) bark else leaf
            CgiKind.PINE -> if (part == 1) bark else needle
            CgiKind.BUSH -> foliage
            CgiKind.GRASS -> blade
            CgiKind.DEAD_TREE -> bark
            CgiKind.STUMP -> if (part == 2) rings else bark
            CgiKind.LOG -> if (part == 2) rings else barkAlong
            CgiKind.REEDS -> if (part == 1) fuzz else fibre
            CgiKind.MUSHROOM -> if (part == 1) fibre else if (upward < -0.6f) gill else cap
            CgiKind.TORII -> when {
                part == 2 -> stone
                height > 0.17f -> lacquerAlong
                else -> lacquer
            }
            CgiKind.LANTERN -> when (part) {
                1 -> tile
                2 -> paper
                else -> pebbleStone
            }
            else -> null
        }
    }

    /** Shared scratch of [map]: the triangle's points in the item's space, already scaled. */
    class Corners {
        val p = FloatArray(9)
        /** Picture coordinates of the three corners, in texels: u0, v0, u1, v1, u2, v2. */
        val uv = FloatArray(6)
    }

    /**
     * Lays the picture of [s] onto the triangle whose points are in [c]; [sx], [sy], [sz] are the item's
     * scale, which the points already include.
     */
    /**
     * Lays the picture on the triangle. A [seed] (not zero) makes a box-mapped picture of its own: its scale and
     * where it starts differ a little, so the same stone does not repeat exactly from one item to the next.
     */
    fun map(s: CgiSurfaceSpec, c: Corners, sx: Float, sy: Float, sz: Float, seed: Int = 0) {
        val p = c.p
        val uv = c.uv
        val e1x = p[3] - p[0]; val e1y = p[4] - p[1]; val e1z = p[5] - p[2]
        val e2x = p[6] - p[0]; val e2y = p[7] - p[1]; val e2z = p[8] - p[2]
        val nx = abs(e1y * e2z - e1z * e2y)
        val ny = abs(e1z * e2x - e1x * e2z)
        val nz = abs(e1x * e2y - e1y * e2x)
        val d = if (seed == 0) s.density else s.density * (0.8f + (seed and 255) * (0.5f / 255f))
        val ox = if (seed == 0) 0f else ((seed ushr 8) and 255).toFloat()
        val oy = if (seed == 0) 0f else ((seed ushr 16) and 255).toFloat()
        when (s.map) {
            CgiMap.BOX -> for (k in 0..2) {
                val x = p[k * 3]; val y = p[k * 3 + 1]; val z = p[k * 3 + 2]
                if (ny >= nx && ny >= nz) { uv[k * 2] = x * d; uv[k * 2 + 1] = z * d }
                else if (nx >= nz) { uv[k * 2] = z * d; uv[k * 2 + 1] = -y * d }
                else { uv[k * 2] = x * d; uv[k * 2 + 1] = -y * d }
                uv[k * 2] += ox
                uv[k * 2 + 1] += oy
            }
            CgiMap.ALONG_X -> for (k in 0..2) {
                val x = p[k * 3]; val y = p[k * 3 + 1]; val z = p[k * 3 + 2]
                if (ny >= nz) { uv[k * 2] = z * d; uv[k * 2 + 1] = x * d }
                else { uv[k * 2] = y * d; uv[k * 2 + 1] = x * d }
            }
            CgiMap.FACE -> {
                // A whole number of panels on every side, so their rims meet the edges of the box
                val ax = max(1f, Math.round(sx).toFloat()) / max(1e-4f, sx)
                val ay = max(1f, Math.round(sy).toFloat()) / max(1e-4f, sy)
                val az = max(1f, Math.round(sz).toFloat()) / max(1e-4f, sz)
                for (k in 0..2) {
                    val x = (p[k * 3] + sx * 0.5f) * ax * 256f
                    val y = (p[k * 3 + 1] + sy * 0.5f) * ay * 256f
                    val z = (p[k * 3 + 2] + sz * 0.5f) * az * 256f
                    if (ny >= nx && ny >= nz) { uv[k * 2] = x; uv[k * 2 + 1] = z }
                    else if (nx >= nz) { uv[k * 2] = z; uv[k * 2 + 1] = y }
                    else { uv[k * 2] = x; uv[k * 2 + 1] = y }
                }
            }
            CgiMap.BALL -> {
                // As many copies round the ball as its size asks for, so large balls keep fine detail
                val size = max(sx, max(sy, sz))
                val round = max(2f, Math.round(size * 2f).toFloat())
                for (k in 0..2) {
                    val x = p[k * 3] / max(1e-4f, sx); val y = p[k * 3 + 1] / max(1e-4f, sy); val z = p[k * 3 + 2] / max(1e-4f, sz)
                    val len = sqrt(x * x + y * y + z * z) + 1e-9f
                    uv[k * 2] = (atan2(z, x) / (2f * PI.toFloat())) * round * 256f
                    uv[k * 2 + 1] = (acos((y / len).coerceIn(-1f, 1f)) / PI.toFloat()) * (round / 2f) * 256f
                }
                unwrap(uv, 0, round * 256f)
            }
            CgiMap.ROUND -> {
                if (ny > nx + nz) {
                    for (k in 0..2) { uv[k * 2] = p[k * 3] * d; uv[k * 2 + 1] = p[k * 3 + 2] * d }
                } else {
                    for (k in 0..2) {
                        val x = p[k * 3] / max(1e-4f, sx); val z = p[k * 3 + 2] / max(1e-4f, sz)
                        uv[k * 2] = (atan2(z, x) / (2f * PI.toFloat())) * 512f
                        uv[k * 2 + 1] = -p[k * 3 + 1] * d
                    }
                    // A point on the axis has no direction of its own: it takes the middle of the others
                    for (k in 0..2) {
                        if (abs(p[k * 3]) < 1e-5f && abs(p[k * 3 + 2]) < 1e-5f) {
                            val a = (k + 1) % 3; val b = (k + 2) % 3
                            var other = uv[b * 2]
                            if (other - uv[a * 2] > 256f) other -= 512f else if (uv[a * 2] - other > 256f) other += 512f
                            uv[k * 2] = (uv[a * 2] + other) * 0.5f
                        }
                    }
                    unwrap(uv, 0, 512f)
                }
            }
            CgiMap.TORUS -> {
                for (k in 0..2) {
                    val x = p[k * 3] / max(1e-4f, sx); val y = p[k * 3 + 1] / max(1e-4f, sy); val z = p[k * 3 + 2] / max(1e-4f, sz)
                    uv[k * 2] = (atan2(z, x) / (2f * PI.toFloat())) * 1024f
                    uv[k * 2 + 1] = (atan2(y, sqrt(x * x + z * z) - 0.36f) / (2f * PI.toFloat())) * 256f
                }
                unwrap(uv, 0, 1024f)
                unwrap(uv, 1, 256f)
            }
            CgiMap.RING -> {
                // The cut end of a trunk: rings around its middle
                val flatY = ny >= nx
                for (k in 0..2) {
                    val x = p[k * 3] / max(1e-4f, sx); val y = p[k * 3 + 1] / max(1e-4f, sy); val z = p[k * 3 + 2] / max(1e-4f, sz)
                    if (flatY) { uv[k * 2] = 128f + x / 0.27f * 127f; uv[k * 2 + 1] = 128f + z / 0.27f * 127f }
                    else { uv[k * 2] = 128f + y / 0.14f * 127f; uv[k * 2 + 1] = 128f + z / 0.14f * 127f }
                }
            }
            CgiMap.LEAF -> {
                // The longest side runs from tip to stem; the tip is its end farther from the third corner
                var a = 0; var b = 1; var longest = -1f
                for (k in 0..2) {
                    val l = dist2(p, k, (k + 1) % 3)
                    if (l > longest) { longest = l; a = k; b = (k + 1) % 3 }
                }
                val side = 3 - a - b
                val tip = if (dist2(p, a, side) >= dist2(p, b, side)) a else b
                val stem = a + b - tip
                uv[tip * 2] = 128f; uv[tip * 2 + 1] = 4f
                uv[stem * 2] = 128f; uv[stem * 2 + 1] = 251f
                uv[side * 2] = 244f; uv[side * 2 + 1] = 144f
            }
            CgiMap.BLADE -> {
                var tip = 0
                for (k in 1..2) if (p[k * 3 + 1] > p[tip * 3 + 1]) tip = k
                val a = (tip + 1) % 3
                val b = (tip + 2) % 3
                uv[tip * 2] = 128f; uv[tip * 2 + 1] = 4f
                uv[a * 2] = 40f; uv[a * 2 + 1] = 251f
                uv[b * 2] = 216f; uv[b * 2 + 1] = 251f
            }
            CgiMap.CONE -> {
                var tip = 0
                for (k in 1..2) if (p[k * 3 + 1] > p[tip * 3 + 1]) tip = k
                val a = (tip + 1) % 3
                val b = (tip + 2) % 3
                uv[tip * 2] = 128f; uv[tip * 2 + 1] = 4f
                uv[a * 2] = 0f; uv[a * 2 + 1] = 251f
                uv[b * 2] = 255f; uv[b * 2 + 1] = 251f
            }
            CgiMap.SHOJI -> {
                // One lattice per window; the windows are 0.17 wide from height 0.09 to 0.23
                val alongX = nz >= nx
                for (k in 0..2) {
                    val across = if (alongX) p[k * 3] / max(1e-4f, sx) else p[k * 3 + 2] / max(1e-4f, sz)
                    uv[k * 2] = 128f + across / 0.085f * 127f
                    uv[k * 2 + 1] = 254f - (p[k * 3 + 1] / max(1e-4f, sy) - 0.09f) / 0.14f * 253f
                }
            }
        }
    }

    /** Keeps the corners of one triangle on the same side of the seam of a picture that goes all the way round. */
    private fun unwrap(uv: FloatArray, axis: Int, period: Float) {
        val first = uv[axis]
        for (k in 1..2) {
            val i = k * 2 + axis
            if (uv[i] - first > period / 2f) uv[i] -= period
            else if (first - uv[i] > period / 2f) uv[i] += period
        }
    }

    private fun dist2(p: FloatArray, a: Int, b: Int): Float {
        val x = p[a * 3] - p[b * 3]; val y = p[a * 3 + 1] - p[b * 3 + 1]; val z = p[a * 3 + 2] - p[b * 3 + 2]
        return x * x + y * y + z * z
    }

    // ---- soft darkening of hollows and bases ----

    /**
     * How open each point of a mesh is to the light: below 1 in hollows, near the ground and deep in the
     * leaves, a little above 1 on sharp outer edges.
     */
    fun openness(mesh: CgiMesh, kind: CgiKind): FloatArray {
        val n = mesh.vertexCount
        val out = FloatArray(n) { 1f }
        if (kind == CgiKind.PLANE || kind == CgiKind.WATER || kind == CgiKind.GRASS) return out
        val solid = kind != CgiKind.TREE && kind != CgiKind.ROUND_TREE && kind != CgiKind.PINE && kind != CgiKind.REEDS &&
            kind != CgiKind.IMPORTED
        if (solid) hollows(mesh, out)
        if (kind != CgiKind.MOON) {
            val low = mesh.min.y
            val tall = max(1e-4f, mesh.max.y - low)
            for (v in 0 until n) {
                val h = ((mesh.pos[v * 3 + 1] - low) / (tall * 0.45f)).coerceIn(0f, 1f)
                out[v] *= 0.72f + 0.28f * h * (2f - h)
            }
        }
        if (kind == CgiKind.TREE || kind == CgiKind.ROUND_TREE) {
            // Leaves deep inside the crown get less light than those on the outside
            val leafy = BooleanArray(n)
            for (t in 0 until mesh.triCount) if (mesh.part[t] != 1) for (k in 0..2) leafy[mesh.tri[t * 3 + k]] = true
            for (v in 0 until n) {
                if (!leafy[v]) continue
                val x = mesh.pos[v * 3]; val y = mesh.pos[v * 3 + 1] - 0.27f; val z = mesh.pos[v * 3 + 2]
                val d = sqrt(x * x + y * y * 1.6f + z * z)
                out[v] = 0.58f + 0.5f * ((d - 0.1f) / 0.34f).coerceIn(0f, 1f)
            }
        }
        return out
    }

    /** Compares each point with its neighbours: neighbours above its tangent plane mean it lies in a hollow. */
    private fun hollows(mesh: CgiMesh, out: FloatArray) {
        val n = mesh.vertexCount
        val p = mesh.pos
        val tri = mesh.tri
        val nrm = FloatArray(n * 3)
        for (t in 0 until mesh.triCount) {
            val a = tri[t * 3] * 3; val b = tri[t * 3 + 1] * 3; val c = tri[t * 3 + 2] * 3
            val e1x = p[b] - p[a]; val e1y = p[b + 1] - p[a + 1]; val e1z = p[b + 2] - p[a + 2]
            val e2x = p[c] - p[a]; val e2y = p[c + 1] - p[a + 1]; val e2z = p[c + 2] - p[a + 2]
            val fx = e1y * e2z - e1z * e2y
            val fy = e1z * e2x - e1x * e2z
            val fz = e1x * e2y - e1y * e2x
            for (v in intArrayOf(a, b, c)) { nrm[v] += fx; nrm[v + 1] += fy; nrm[v + 2] += fz }
        }
        val sum = FloatArray(n)
        val count = IntArray(n)
        for (t in 0 until mesh.triCount) {
            for (k in 0..2) {
                val a = tri[t * 3 + k]
                for (other in 1..2) {
                    val b = tri[t * 3 + (k + other) % 3]
                    val x = p[b * 3] - p[a * 3]; val y = p[b * 3 + 1] - p[a * 3 + 1]; val z = p[b * 3 + 2] - p[a * 3 + 2]
                    val len = sqrt(x * x + y * y + z * z)
                    val nl = sqrt(nrm[a * 3] * nrm[a * 3] + nrm[a * 3 + 1] * nrm[a * 3 + 1] + nrm[a * 3 + 2] * nrm[a * 3 + 2])
                    if (len < 1e-6f || nl < 1e-9f) continue
                    sum[a] += (x * nrm[a * 3] + y * nrm[a * 3 + 1] + z * nrm[a * 3 + 2]) / (len * nl)
                    count[a]++
                }
            }
        }
        for (v in 0 until n) {
            if (count[v] == 0) continue
            val c = sum[v] / count[v]
            out[v] = if (c > 0f) 1f - min(0.4f, c * 1.2f) else 1f + min(0.12f, -c * 0.3f)
        }
    }

    // ---- the pictures ----

    private fun hash(x: Int, y: Int, seed: Int): Float {
        var h = x * 374761393 + y * 668265263 + seed * 1442695041
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return (h and 0xFFFF) / 65535f
    }

    /** Smooth noise on a lattice of [px] by [py] cells that repeats at the edges of the picture. */
    private fun noise(u: Float, v: Float, px: Int, py: Int, seed: Int): Float {
        val x = u * px
        val y = v * py
        val ix = floor(x).toInt()
        val iy = floor(y).toInt()
        var fx = x - ix
        var fy = y - iy
        fx = fx * fx * (3f - 2f * fx)
        fy = fy * fy * (3f - 2f * fy)
        val x0 = Math.floorMod(ix, px); val x1 = Math.floorMod(ix + 1, px)
        val y0 = Math.floorMod(iy, py); val y1 = Math.floorMod(iy + 1, py)
        val a = hash(x0, y0, seed); val b = hash(x1, y0, seed)
        val c = hash(x0, y1, seed); val d = hash(x1, y1, seed)
        return (a + (b - a) * fx) + ((c + (d - c) * fx) - (a + (b - a) * fx)) * fy
    }

    /** Several layers of noise, each twice as fine and half as strong; the result is around 0.5. */
    private fun fractal(u: Float, v: Float, px: Int, py: Int, layers: Int, seed: Int): Float {
        var sum = 0f
        var amp = 1f
        var total = 0f
        var x = px
        var y = py
        for (i in 0 until layers) {
            sum += noise(u, v, x, y, seed + i * 17) * amp
            total += amp
            amp *= 0.55f
            x *= 2
            y *= 2
        }
        return sum / total
    }

    /** Distances to the nearest and second nearest of one random point per cell, and that cell's own number. */
    private class Cell {
        var near = 0f
        var next = 0f
        var id = 0f
        var dx = 0f
        var dy = 0f
    }

    private fun cells(u: Float, v: Float, px: Int, py: Int, seed: Int, out: Cell) {
        val x = u * px
        val y = v * py
        val ix = floor(x).toInt()
        val iy = floor(y).toInt()
        var near = 9f
        var next = 9f
        for (j in -1..1) for (i in -1..1) {
            val cx = Math.floorMod(ix + i, px)
            val cy = Math.floorMod(iy + j, py)
            val qx = ix + i + 0.15f + 0.7f * hash(cx, cy, seed) - x
            val qy = iy + j + 0.15f + 0.7f * hash(cx, cy, seed + 1) - y
            val d = qx * qx + qy * qy
            if (d < near) {
                next = near
                near = d
                out.id = hash(cx, cy, seed + 2)
                out.dx = -qx
                out.dy = -qy
            } else if (d < next) {
                next = d
            }
        }
        out.near = sqrt(near)
        out.next = sqrt(next)
    }

    private fun step(a: Float, b: Float, x: Float): Float {
        val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private class Texel {
        var h = 0.5f
        var r = 1f
        var g = 1f
        var b = 1f
        var spot = false
        fun grey(v: Float) { r = v; g = v; b = v }
    }

    private fun make(id: Int): CgiPicture {
        val size = CgiPicture.SIZE
        val base = IntArray(size * size)
        val t = Texel()
        val cell = Cell()
        for (y in 0 until size) for (x in 0 until size) {
            val u = (x + 0.5f) / size
            val v = (y + 0.5f) / size
            t.h = 0.5f
            t.grey(1f)
            t.spot = false
            paint(id, u, v, t, cell)
            val h = (t.h * 255f).toInt().coerceIn(0, 255)
            base[y * size + x] = if (t.spot) h shl 24 else (h shl 24) or (part(t.r) shl 16) or (part(t.g) shl 8) or part(t.b)
        }
        return pictureOf(base)
    }

    /** A picture with its smaller copies, made from its largest level. */
    private fun pictureOf(base: IntArray): CgiPicture {
        val size = CgiPicture.SIZE
        val levels = ArrayList<IntArray>(CgiPicture.LEVELS)
        levels.add(base)
        var side = size
        while (levels.size < CgiPicture.LEVELS) {
            val from = levels.last()
            val half = side / 2
            val next = IntArray(half * half)
            for (y in 0 until half) for (x in 0 until half) {
                val a = from[y * 2 * side + x * 2]; val b = from[y * 2 * side + x * 2 + 1]
                val c = from[(y * 2 + 1) * side + x * 2]; val d = from[(y * 2 + 1) * side + x * 2 + 1]
                var out = 0
                var shift = 0
                while (shift < 32) {
                    val sum = ((a ushr shift) and 255) + ((b ushr shift) and 255) + ((c ushr shift) and 255) + ((d ushr shift) and 255)
                    out = out or (((sum + 2) / 4) shl shift)
                    shift += 8
                }
                next[y * half + x] = out
            }
            levels.add(next)
            side = half
        }
        return CgiPicture(levels.toTypedArray())
    }

    private fun part(v: Float): Int = (v * 128f).toInt().coerceIn(1, 255)

    private fun paint(id: Int, u: Float, v: Float, t: Texel, c: Cell) {
        when (id) {
            STONE -> {
                val n = fractal(u, v, 4, 4, 6, 3)
                cells(u + (n - 0.5f) * 0.5f, v + (fractal(u, v, 5, 5, 4, 91) - 0.5f) * 0.5f, 4, 4, 11, c)
                // Cracks show only here and there, so they do not close into a net
                val crack = (1f - step(0.01f, 0.07f, c.next - c.near)) * step(0.42f, 0.62f, fractal(u, v, 5, 5, 3, 13))
                val speck = noise(u, v, 96, 96, 29)
                t.h = 0.34f + (n - 0.5f) * 1.1f + (speck - 0.5f) * 0.22f + (c.id - 0.5f) * 0.2f - crack * 0.34f + 0.2f
                val lum = 1f + (n - 0.5f) * 0.55f + (speck - 0.5f) * 0.3f + (c.id - 0.5f) * 0.16f - crack * 0.42f
                val moss = step(0.56f, 0.7f, fractal(u, v, 3, 3, 4, 47))
                t.r = lum * (1f - 0.16f * moss)
                t.g = lum * (1f + 0.16f * moss)
                t.b = lum * (1f - 0.24f * moss)
            }
            MARBLE -> {
                val n = fractal(u, v, 4, 4, 5, 5)
                val vein = abs(sin((u * 2f + v * 1f + (n - 0.5f) * 2.6f) * 2f * PI.toFloat()))
                val thin = (1f - vein).let { it * it * it * it * it }
                val fine = 1f - step(0f, 0.07f, abs(fractal(u, v, 6, 6, 4, 63) - 0.5f))
                val cloud = fractal(u, v, 3, 3, 3, 77)
                val lum = 1.04f + (cloud - 0.5f) * 0.5f - thin * 0.38f - fine * 0.14f
                t.r = lum + thin * 0.3f
                t.g = lum + thin * 0.3f
                t.b = lum + thin * 0.34f
                t.h = 0.55f - thin * 0.22f - fine * 0.08f + (noise(u, v, 64, 64, 8) - 0.5f) * 0.06f
            }
            BRICK -> {
                val row = floor(v * 4f).toInt()
                val x = u * 2f + if (row % 2 == 0) 0f else 0.5f
                val col = floor(x).toInt()
                val edgeX = min(x - col, col + 1 - x) * 128f
                val edgeY = min(v * 4f - row, row + 1 - v * 4f) * 64f
                val edge = min(edgeX, edgeY) + (fractal(u, v, 16, 16, 3, 14) - 0.5f) * 5f
                val bevel = step(1.5f, 9f, edge)
                val n = fractal(u, v, 8, 8, 4, 21)
                val speck = noise(u, v, 128, 128, 6)
                val own = hash(Math.floorMod(col, 2), row, 33)
                t.h = 0.12f + bevel * 0.55f + (n - 0.5f) * 0.4f + (speck - 0.5f) * 0.14f
                val lum = (0.62f + bevel * 0.4f) * (0.86f + own * 0.3f) + (n - 0.5f) * 0.35f + (speck - 0.5f) * 0.22f
                t.r = lum * (1f + 0.06f * own)
                t.g = lum
                t.b = lum * (1f - 0.08f * own)
            }
            PANEL -> {
                val x = u * 256f
                val y = v * 256f
                val edge = min(min(x, 256f - x), min(y, 256f - y))
                val rim = step(3f, 17f, edge)
                val inner = step(34f, 40f, edge)
                val n = fractal(u, v, 6, 6, 5, 41)
                val rx = min(abs(x - 25f), abs(x - 231f))
                val ry = min(abs(y - 25f), abs(y - 231f))
                val rivet = max(0f, 1f - sqrt(rx * rx + ry * ry) / 8f)
                val scratch = 1f - step(0f, 0.012f, abs(noise(u, v, 3, 3, 55) - noise(v, u, 5, 5, 56)))
                t.h = 0.12f + rim * 0.5f - inner * 0.1f + sqrt(rivet) * 0.34f + (n - 0.5f) * 0.16f - scratch * 0.04f
                val lum = 0.6f + rim * 0.46f - inner * 0.04f + (n - 0.5f) * 0.34f + rivet * 0.18f + scratch * 0.14f +
                    (noise(u, v, 128, 128, 57) - 0.5f) * 0.1f
                t.grey(lum)
            }
            BARK -> {
                val wobble = fractal(u, v, 6, 4, 5, 71) - 0.5f
                val across = u * 11f + wobble * 3.2f
                val wave = abs(across - floor(across) - 0.5f) * 2f
                val broken = fractal(u, v, 11, 5, 3, 72)
                val ridge = step(0.02f, 0.55f, wave + (broken - 0.5f) * 0.9f)
                val fine = fractal(u, v, 48, 6, 3, 73)
                t.h = 0.12f + ridge * 0.52f + (fine - 0.5f) * 0.75f + (broken - 0.5f) * 0.3f
                val lum = 0.64f + ridge * 0.46f + (fine - 0.5f) * 0.72f + (broken - 0.5f) * 0.36f
                val moss = step(0.6f, 0.74f, fractal(u, v, 3, 3, 4, 74))
                t.r = lum * (1.03f - 0.14f * moss)
                t.g = lum * (1f + 0.14f * moss)
                t.b = lum * (0.95f - 0.16f * moss)
            }
            RINGS -> {
                val dx = u - 0.5f
                val dy = v - 0.5f
                val wobble = fractal(u, v, 4, 4, 4, 81) - 0.5f
                val r = sqrt(dx * dx + dy * dy) * 2f + wobble * 0.12f
                val ring = sin(r * 11f * 2f * PI.toFloat()) * 0.5f + 0.5f
                val dark = ring * ring * ring
                val split = (1f - step(0f, 0.018f, abs(noise(atan2(dy, dx) / (2f * PI.toFloat()) + 0.5f, r * 0.2f, 7, 3, 82) - 0.5f))) * step(0.15f, 0.6f, r)
                val rim = step(0.84f, 0.9f, r)
                t.h = 0.55f - dark * 0.18f - split * 0.3f + rim * 0.2f + (noise(u, v, 96, 96, 83) - 0.5f) * 0.14f
                val lum = 1.1f - dark * 0.34f - split * 0.36f - rim * 0.5f + wobble * 0.3f
                t.r = lum
                t.g = lum * (1f - 0.05f * dark)
                t.b = lum * (1f - 0.14f * dark)
            }
            LEAF -> {
                val d = abs(u - 0.5f) * 2f
                val mid = 1f - step(0.02f, 0.11f, d)
                val at = v * 7f + d * 3.2f
                val side = (1f - step(0.04f, 0.18f, abs(at - floor(at) - 0.5f))) * step(0.08f, 0.2f, d)
                val n = fractal(u, v, 8, 8, 4, 101)
                val edge = step(0.55f, 1f, d)
                t.h = 0.42f + mid * 0.3f + side * 0.17f + d * 0.14f + (n - 0.5f) * 0.3f
                val lum = 1.12f - v * 0.36f + mid * 0.36f + side * 0.2f - edge * 0.18f + (n - 0.5f) * 0.4f
                t.r = lum * (1f + 0.16f * (1f - v) * n)
                t.g = lum * 1.02f
                t.b = lum * (0.9f - 0.1f * (1f - v))
            }
            PETAL -> {
                val d = abs(u - 0.5f) * 2f
                val streak = fractal(u * 1f, v, 24, 3, 3, 111) - 0.5f
                val mid = 1f - step(0.01f, 0.09f, d)
                t.h = 0.45f + mid * 0.16f + d * 0.18f + streak * 0.3f
                val heart = step(0.45f, 1f, v)
                val lum = 1.03f - heart * 0.3f + streak * 0.34f + mid * 0.12f - step(0.6f, 1f, d) * 0.08f
                t.r = lum
                t.g = lum * (1f + 0.14f * (1f - v)) * (1f - 0.2f * heart)
                t.b = lum * (1f + 0.08f * (1f - v)) * (1f - 0.08f * heart)
            }
            BLADE -> {
                val d = abs(u - 0.5f) * 2f
                val streak = noise(u, v, 40, 3, 121) - 0.5f
                val mid = 1f - step(0.03f, 0.2f, d)
                t.h = 0.45f + mid * 0.3f + streak * 0.35f
                val rise = 1f - v
                val lum = 0.76f + rise * 0.66f + mid * 0.16f + streak * 0.26f
                t.r = lum * (0.92f + 0.4f * rise * rise)
                t.g = lum
                t.b = lum * (0.95f - 0.2f * rise)
            }
            NEEDLE -> {
                val n = noise(u, v, 70, 6, 131)
                val clump = fractal(u, v, 14, 7, 3, 132)
                val saw = abs(v * 5f + abs(u * 9f - floor(u * 9f) - 0.5f) * 1.1f + (clump - 0.5f) * 1.2f).let { it - floor(it) }
                t.h = 0.2f + saw * 0.42f + (n - 0.5f) * 0.55f + (clump - 0.5f) * 0.3f
                val lum = 0.74f + v * 0.36f + saw * 0.36f + (n - 0.5f) * 0.55f + (clump - 0.5f) * 0.3f
                t.r = lum * (0.95f + 0.2f * saw * v)
                t.g = lum
                t.b = lum * (1.02f - 0.14f * v)
            }
            FOLIAGE -> {
                val n = fractal(u, v, 12, 12, 3, 141)
                cells(u + (n - 0.5f) * 0.06f, v + (n - 0.5f) * 0.05f, 13, 13, 142, c)
                val gap = 1f - step(0.02f, 0.2f, c.next - c.near)
                val dome = max(0f, 1f - c.near * 1.25f)
                val rib = 1f - step(0f, 0.07f, abs(c.dx * (c.id - 0.5f) * 2f + c.dy * (1f - abs(c.id - 0.5f))))
                t.h = 0.12f + dome * 0.72f - gap * 0.1f + rib * 0.08f
                val lum = 0.55f + c.id * 0.62f + dome * 0.36f - gap * 0.3f + rib * 0.14f + (n - 0.5f) * 0.2f
                val warm = hash((c.id * 977f).toInt(), 3, 143)
                t.r = lum * (0.88f + 0.34f * warm)
                t.g = lum
                t.b = lum * (1.08f - 0.34f * warm)
            }
            GROUND -> {
                val n = fractal(u, v, 4, 4, 6, 151)
                val patch = fractal(u, v, 3, 3, 3, 152)
                cells(u, v, 14, 14, 153, c)
                val stone = if (c.id > 0.56f) step(0f, 0.12f, 0.16f + (c.id - 0.56f) * 0.55f - c.near) else 0f
                val grit = noise(u, v, 128, 128, 154) - 0.5f
                t.h = 0.34f + (n - 0.5f) * 0.9f + stone * (0.3f - c.near * 0.3f) + grit * 0.22f
                val lum = 1f + (n - 0.5f) * 0.6f + stone * ((c.id - 0.75f) * 0.7f + 0.06f) + grit * 0.28f
                t.r = lum * (1f + (patch - 0.5f) * 0.4f)
                t.g = lum
                t.b = lum * (1f - (patch - 0.5f) * 0.4f)
            }
            CRATER -> {
                val n = fractal(u, v, 4, 4, 6, 161)
                var h = 0.5f + (n - 0.5f) * 0.55f
                var lum = 1.02f - step(0.52f, 0.64f, fractal(u, v, 2, 2, 4, 162)) * 0.3f + (n - 0.5f) * 0.3f
                for (scale in 0..1) {
                    val count = if (scale == 0) 4 else 11
                    cells(u, v, count, count, 163 + scale * 5, c)
                    if (c.id < 0.35f) continue
                    val radius = 0.18f + (c.id - 0.35f) * 0.42f
                    val d = c.near / radius
                    val deep = if (scale == 0) 0.34f else 0.22f
                    if (d < 1f) {
                        h -= deep * (1f - d * d)
                        lum -= 0.14f * (1f - d * d)
                    }
                    val rim = exp(-(d - 1f) * (d - 1f) * 26f)
                    h += rim * deep * 0.7f
                    lum += rim * 0.14f
                }
                t.h = h
                t.grey(lum)
            }
            WATER -> {
                val two = 2f * PI.toFloat()
                val warp = fractal(u, v, 4, 4, 4, 171) - 0.5f
                val a = sin((u * 3f + v * 1f + warp * 0.9f) * two)
                val b = sin((u * -1f + v * 4f - warp * 0.7f) * two)
                val d = sin((u * 5f + v * 3f + warp * 1.3f) * two)
                t.h = 0.5f + a * 0.14f + b * 0.11f + d * 0.06f + warp * 0.3f
                cells(u + warp * 0.34f, v - warp * 0.3f, 6, 6, 172, c)
                val caustic = 1f - step(0.01f, 0.14f, c.next - c.near)
                val lum = 0.97f + (a + b) * 0.06f + caustic * 0.16f
                t.r = lum * 0.96f
                t.g = lum * (1f + caustic * 0.08f)
                t.b = lum * (1.04f + caustic * 0.05f)
            }
            FLUTE -> {
                val phase = u * 8f - floor(u * 8f)
                val across = (phase - 0.5f) * 2.3f
                val groove = sqrt(max(0f, 1f - across * across))
                val n = fractal(u, v, 8, 8, 5, 181)
                val speck = noise(u, v, 128, 128, 182) - 0.5f
                t.h = 0.72f - groove * 0.5f + (n - 0.5f) * 0.22f + speck * 0.1f
                val lum = 1.14f - groove * 0.3f + (n - 0.5f) * 0.4f + speck * 0.2f
                t.grey(lum)
            }
            STRATA -> {
                val bend = fractal(u, v, 4, 4, 4, 191) - 0.5f
                val y = v * 7f + bend * 1.6f
                val band = floor(y).toInt()
                val own = hash(Math.floorMod(band, 7), 0, 192)
                val within = y - band
                val ledge = step(0f, 0.16f, within)
                val grit = noise(u, v, 128, 128, 193) - 0.5f
                t.h = 0.25f + own * 0.3f + ledge * 0.3f - step(0.7f, 1f, within) * 0.12f + grit * 0.22f + bend * 0.3f
                val lum = 0.72f + own * 0.5f + ledge * 0.12f + grit * 0.24f + bend * 0.2f
                t.r = lum * (1f + (own - 0.5f) * 0.18f)
                t.g = lum
                t.b = lum * (1f - (own - 0.5f) * 0.18f)
            }
            LACQUER -> {
                val bend = fractal(u, v, 3, 1, 3, 201) - 0.5f
                val line = sin((u * 9f + bend * 1.6f) * 2f * PI.toFloat()) * 0.5f + 0.5f
                val dark = line * line * line
                val fine = noise(u, v, 90, 6, 202) - 0.5f
                val worn = step(0.64f, 0.8f, fractal(u, v, 4, 3, 3, 203))
                t.h = 0.55f - dark * 0.16f + fine * 0.16f - worn * 0.08f
                val lum = 1.05f - dark * 0.2f + fine * 0.22f + bend * 0.16f - worn * 0.2f
                t.grey(lum)
            }
            PAPER -> {
                val x = u * 256f
                val y = v * 256f
                val frame = min(min(x, 256f - x), min(y, 256f - y))
                val bar = min(min(abs(x - 85f), abs(x - 171f)), abs(y - 128f))
                val wood = max(1f - step(10f, 15f, frame), 1f - step(4f, 8f, bar))
                val n = fractal(u, v, 16, 16, 4, 211)
                val warm = 1f - min(1f, sqrt((u - 0.5f) * (u - 0.5f) + (v - 0.62f) * (v - 0.62f)) * 1.6f)
                t.h = 0.35f + wood * 0.4f + (n - 0.5f) * 0.12f
                val lum = (0.88f + warm * 0.3f + (n - 0.5f) * 0.22f) * (1f - wood * 0.72f)
                t.r = lum
                t.g = lum * (0.96f + warm * 0.08f)
                t.b = lum * (0.9f + warm * 0.1f)
            }
            TILE -> {
                val row = floor(v * 5f).toInt()
                val x = u * 6f + if (row % 2 == 0) 0f else 0.5f
                val across = (x - floor(x) - 0.5f) * 2f
                val down = v * 5f - row
                val round = sqrt(max(0f, 1f - across * across))
                val lip = step(0.62f + round * 0.3f, 0.72f + round * 0.3f, down)
                val n = fractal(u, v, 10, 10, 4, 221)
                t.h = 0.18f + round * 0.46f + down * 0.2f - lip * 0.36f + (n - 0.5f) * 0.2f
                val lum = 0.72f + round * 0.36f + down * 0.14f - lip * 0.4f + (n - 0.5f) * 0.45f
                t.grey(lum)
            }
            CAP -> {
                val n = fractal(u, v, 8, 8, 4, 231)
                cells(u + (n - 0.5f) * 0.05f, v - (n - 0.5f) * 0.05f, 6, 6, 232, c)
                val radius = if (c.id > 0.22f) 0.12f + c.id * 0.2f else 0f
                if (c.near < radius) {
                    t.spot = true
                    t.h = 0.68f + 0.2f * (1f - c.near / max(1e-4f, radius)) + (n - 0.5f) * 0.2f
                } else {
                    t.h = 0.45f + (n - 0.5f) * 0.3f
                    t.grey(1f + (n - 0.5f) * 0.45f + (noise(u, v, 96, 96, 233) - 0.5f) * 0.12f)
                }
            }
            GILL -> {
                val turn = atan2(v - 0.5f, u - 0.5f) / (2f * PI.toFloat())
                val fin = sin((turn * 46f + (fractal(u, v, 6, 6, 3, 241) - 0.5f) * 0.8f) * 2f * PI.toFloat())
                t.h = 0.5f + fin * 0.3f
                t.r = 1.12f + fin * 0.2f
                t.g = 1.5f + fin * 0.3f
                t.b = 1.4f + fin * 0.28f
            }
            FIBRE -> {
                val line = noise(u, v, 48, 3, 251) - 0.5f
                val fine = noise(u, v, 128, 12, 252) - 0.5f
                t.h = 0.5f + line * 0.5f + fine * 0.25f
                t.grey(1f + line * 0.4f + fine * 0.24f)
            }
            FUZZ -> {
                val a = noise(u, v, 80, 80, 261) - 0.5f
                val b = fractal(u, v, 20, 20, 3, 262) - 0.5f
                t.h = 0.5f + a * 0.55f + b * 0.4f
                t.grey(1f + a * 0.6f + b * 0.4f)
            }
            GRAIN -> {
                val n = fractal(u, v, 6, 6, 5, 271) - 0.5f
                val speck = noise(u, v, 128, 128, 272) - 0.5f
                t.h = 0.5f + n * 0.5f + speck * 0.22f
                t.grey(1f + n * 0.2f + speck * 0.1f)
            }
            METAL -> {
                val brush = noise(u, v, 4, 128, 281) - 0.5f
                val wide = noise(u, v, 2, 24, 282) - 0.5f
                val dent = fractal(u, v, 5, 5, 3, 283) - 0.5f
                t.h = 0.5f + brush * 0.3f + dent * 0.4f
                t.grey(1f + brush * 0.34f + wide * 0.26f + dent * 0.12f)
            }
        }
    }
}
