@file:Suppress("UNCHECKED_CAST")

package com.example.videoeditor

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.floor

private typealias JMap = Map<String, Any?>

/**
 * A model read from a file on the phone.
 * [uv] and [image] give a picture for the surface; [paint] gives a colour per point (from the file itself);
 * [colour] is the one colour of the file's material, used when there is no picture.
 */
internal class CgiImported(
    val mesh: CgiMesh,
    val colour: Int?,
    val paint: IntArray?,
    val uv: FloatArray?,
    val image: ByteArray?,
    /** OBJ pictures start from the bottom edge; glTF pictures start from the top. */
    val flipV: Boolean
)

/**
 * Reads 3D model files: OBJ (with its MTL and picture), glTF/GLB, STL (binary and ASCII) and PLY (ASCII and
 * binary little-endian). Nothing here touches Android, so it is tested on the JVM. A model is joined into one mesh,
 * its points are welded where they meet and it is scaled so its longest side is 2 units, centred on the origin.
 */
internal object CgiImport {
    /** The same limit the project file uses, so an imported item always saves and reopens. */
    const val MAX_POINTS = 20000
    private val ORDER = listOf("obj", "glb", "gltf", "stl", "ply")

    /** [files] maps lower-case file names to their bytes: the model and any MTL, picture or .bin it needs. */
    fun load(files: Map<String, ByteArray>): CgiImported? {
        for (ext in ORDER) {
            val key = files.keys.firstOrNull { it.substringAfterLast('.', "") == ext } ?: continue
            val bytes = files.getValue(key)
            val raw = when (ext) {
                "obj" -> obj(String(bytes, Charsets.UTF_8), files)
                "glb" -> gltf(bytes, files)
                "gltf" -> gltf(bytes, files)
                "stl" -> stl(bytes)
                else -> ply(bytes)
            } ?: return null
            return finish(raw)
        }
        return null
    }

    /** One colour per point for the item: the file's own paint, or the picture laid onto the points by their UV. */
    fun colours(m: CgiImported, pixels: IntArray?, w: Int, h: Int): IntArray? {
        val uv = m.uv
        if (uv != null && pixels != null && w > 0 && h > 0) {
            val n = uv.size / 2
            return IntArray(n) { v ->
                val fu = uv[v * 2] - floor(uv[v * 2])
                val fv = uv[v * 2 + 1] - floor(uv[v * 2 + 1])
                val ix = (fu * w).toInt().coerceIn(0, w - 1)
                val iy = (if (m.flipV) (1f - fv) * h else fv * h).toInt().coerceIn(0, h - 1)
                pixels[iy * w + ix] or 0xFF000000.toInt()
            }
        }
        return m.paint
    }

    /** Raw corners before welding: 3 positions per corner, optional UV (2) and colour (1) per corner. */
    private class Raw(
        val pos: FloatArray,
        val tris: IntArray,
        val uv: FloatArray?,
        val color: IntArray?,
        val colour: Int?,
        val image: ByteArray?,
        val flipV: Boolean
    )

    private fun finish(r: Raw): CgiImported? {
        val corners = r.pos.size / 3
        if (corners == 0 || r.tris.size < 3) return null
        val index = HashMap<Triple<Float, Float, Float>, Int>()
        val first = ArrayList<Int>()
        val map = IntArray(corners)
        for (c in 0 until corners) {
            val key = Triple(r.pos[c * 3], r.pos[c * 3 + 1], r.pos[c * 3 + 2])
            val w = index[key] ?: run {
                first.add(c)
                if (first.size > MAX_POINTS) return null
                index[key] = first.size - 1
                first.size - 1
            }
            map[c] = w
        }
        val count = first.size
        val pos = FloatArray(count * 3) { r.pos[first[it / 3] * 3 + it % 3] }
        // Centre and scale: the longest side becomes 2 units
        val lo = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE)
        val hi = floatArrayOf(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        for (v in 0 until count) for (k in 0..2) {
            lo[k] = minOf(lo[k], pos[v * 3 + k]); hi[k] = maxOf(hi[k], pos[v * 3 + k])
        }
        val ext = maxOf(hi[0] - lo[0], hi[1] - lo[1], hi[2] - lo[2])
        val scale = if (ext > 1e-9f) 2f / ext else 1f
        for (v in 0 until count) for (k in 0..2) {
            pos[v * 3 + k] = (pos[v * 3 + k] - (lo[k] + hi[k]) * 0.5f) * scale
        }
        val tris = ArrayList<Int>()
        for (t in 0 until r.tris.size / 3) {
            val a = map[r.tris[t * 3]]
            val b = map[r.tris[t * 3 + 1]]
            val c = map[r.tris[t * 3 + 2]]
            if (a == b || b == c || a == c) continue
            tris.add(a); tris.add(b); tris.add(c)
        }
        if (tris.isEmpty()) return null
        val triCount = tris.size / 3
        val mesh = CgiMesh(pos, tris.toIntArray(), IntArray(triCount), BooleanArray(triCount) { true }, false)
        val uv = r.uv?.let { src -> FloatArray(count * 2) { src[first[it / 2] * 2 + it % 2] } }
        val paint = r.color?.let { src -> IntArray(count) { src[first[it]] or 0xFF000000.toInt() } }
        return CgiImported(mesh, r.colour, paint, uv, r.image, r.flipV)
    }

    // ---- small helpers -------------------------------------------------------------------------------------

    private fun baseName(name: String): String = name.substringAfterLast('/').substringAfterLast('\\').trim().lowercase()

    private fun rgb(r: Float, g: Float, b: Float): Int {
        fun c(v: Float) = (v.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        return (0xFF shl 24) or (c(r) shl 16) or (c(g) shl 8) or c(b)
    }

    private class Growable {
        var a = FloatArray(256)
        var n = 0
        fun add(v: Float) {
            if (n == a.size) a = a.copyOf(n * 2)
            a[n++] = v
        }
        fun toArray(): FloatArray = a.copyOf(n)
    }

    private class Ints {
        var a = IntArray(256)
        var n = 0
        fun add(v: Int) {
            if (n == a.size) a = a.copyOf(n * 2)
            a[n++] = v
        }
        fun toArray(): IntArray = a.copyOf(n)
    }

    // ---- OBJ ------------------------------------------------------------------------------------------------

    private data class Mat(val kd: Int? = null, val map: String? = null)

    private fun obj(text: String, files: Map<String, ByteArray>): Raw? {
        val vx = Growable()
        val vt = Growable()
        val pos = Growable()
        val uv = Growable()
        val tris = Ints()
        val corners = HashMap<Triple<Int, Int, Int>, Int>()
        val mats = HashMap<String, Mat>()
        val used = ArrayList<String>()
        var current = ""
        for (line in text.lineSequence()) {
            val s = line.trim()
            if (s.isEmpty() || s.startsWith("#")) continue
            val p = s.split(WS)
            when (p[0]) {
                "v" -> if (p.size >= 4) { vx.add(f(p[1])); vx.add(f(p[2])); vx.add(f(p[3])) }
                "vt" -> if (p.size >= 3) { vt.add(f(p[1])); vt.add(f(p[2])) }
                "mtllib" -> files[baseName(s.substringAfter(' '))]?.let { mtl(String(it, Charsets.UTF_8), mats) }
                "usemtl" -> {
                    current = s.substringAfter(' ', "").trim()
                    if (current !in used) used.add(current)
                }
                "f" -> {
                    val count = p.size - 1
                    val idx = IntArray(count) { k -> corner(p[k + 1], vx, vt, pos, uv, corners) }
                    if (idx.any { it < 0 }) continue
                    for (k in 1 until count - 1) {
                        tris.add(idx[0]); tris.add(idx[k]); tris.add(idx[k + 1])
                    }
                }
            }
        }
        if (tris.n == 0) return null
        val list = if (used.isEmpty()) mats.values.toList() else used.mapNotNull { mats[it] }
        val picture = list.firstOrNull { it.map != null && files.containsKey(baseName(it.map)) }?.map
        val colour = list.firstOrNull { it.kd != null }?.kd
        val image = picture?.let { files[baseName(it)] }
        return Raw(
            pos.toArray(), tris.toArray(),
            if (vt.n > 0 && image != null) uv.toArray() else null,
            null, if (image == null) colour else null, image, true
        )
    }

    /** One corner of a face, "v", "v/vt" or "v/vt/vn", as a raw corner index. Negative indices count from the end. */
    private fun corner(token: String, vx: Growable, vt: Growable, pos: Growable, uv: Growable, corners: HashMap<Triple<Int, Int, Int>, Int>): Int {
        val parts = token.split('/')
        val vCount = vx.n / 3
        val vi = resolve(parts[0].toIntOrNull() ?: return -1, vCount)
        if (vi < 0) return -1
        val tCount = vt.n / 2
        val ti = parts.getOrNull(1)?.takeIf { it.isNotEmpty() }?.toIntOrNull()?.let { resolve(it, tCount) } ?: -1
        // Keyed by the resolved indices: "-1" means a different vertex once more vertices have been read
        val key = Triple(vi, ti, 0)
        corners[key]?.let { return it }
        val index = pos.n / 3
        pos.add(vx.a[vi * 3]); pos.add(vx.a[vi * 3 + 1]); pos.add(vx.a[vi * 3 + 2])
        if (ti >= 0) {
            uv.add(vt.a[ti * 2]); uv.add(vt.a[ti * 2 + 1])
        } else {
            uv.add(0f); uv.add(0f)
        }
        corners[key] = index
        return index
    }

    private fun resolve(i: Int, count: Int): Int = if (i > 0) i - 1 else if (i < 0) count + i else -1

    private fun mtl(text: String, mats: HashMap<String, Mat>) {
        var cur: String? = null
        for (line in text.lineSequence()) {
            val s = line.trim()
            if (s.isEmpty() || s.startsWith("#")) continue
            val p = s.split(WS)
            when (p[0]) {
                "newmtl" -> {
                    cur = s.substringAfter(' ').trim()
                    mats[cur] = Mat()
                }
                "Kd" -> if (cur != null && p.size >= 4) {
                    mats[cur] = (mats[cur] ?: Mat()).copy(kd = rgb(f(p[1]), f(p[2]), f(p[3])))
                }
                "map_Kd" -> if (cur != null) {
                    mats[cur] = (mats[cur] ?: Mat()).copy(map = s.substringAfter(' ').trim())
                }
            }
        }
    }

    // ---- STL ------------------------------------------------------------------------------------------------

    private fun stl(b: ByteArray): Raw? {
        if (b.size >= 84) {
            val count = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getInt(80)
            if (count >= 0 && b.size.toLong() == 84L + 50L * count) return stlBinary(b, count)
        }
        // ASCII: every "vertex x y z" line is one corner; three corners make a triangle
        val pos = Growable()
        var n = 0
        for (line in String(b, Charsets.UTF_8).lineSequence()) {
            val p = line.trim().split(WS)
            if (p.size >= 4 && p[0] == "vertex") {
                pos.add(f(p[1])); pos.add(f(p[2])); pos.add(f(p[3]))
                n++
            }
        }
        val tris = IntArray(n / 3 * 3) { it }
        return Raw(pos.toArray(), tris, null, null, null, null, false)
    }

    private fun stlBinary(b: ByteArray, count: Int): Raw {
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        val pos = FloatArray(count * 9)
        for (t in 0 until count) {
            val off = 84 + 50 * t + 12
            for (k in 0 until 9) pos[t * 9 + k] = bb.getFloat(off + k * 4)
        }
        return Raw(pos, IntArray(count * 3) { it }, null, null, null, null, false)
    }

    // ---- PLY ------------------------------------------------------------------------------------------------

    private class Prop(val name: String, val type: String, val isList: Boolean = false, val itemType: String = "")
    private class Elem(val name: String, val count: Int) { val props = ArrayList<Prop>() }

    private fun ply(b: ByteArray): Raw? {
        val head = String(b, 0, minOf(b.size, 1 shl 16), Charsets.ISO_8859_1)
        val at = head.indexOf("end_header")
        if (at < 0) return null
        var start = at + "end_header".length
        if (start < b.size && b[start] == '\r'.code.toByte()) start++
        if (start < b.size && b[start] == '\n'.code.toByte()) start++
        val elems = ArrayList<Elem>()
        var format = ""
        for (line in head.substring(0, at).lines()) {
            val p = line.trim().split(WS)
            when (p[0]) {
                "format" -> format = p.getOrElse(1) { "" }
                "element" -> if (p.size >= 3) elems.add(Elem(p[1], p[2].toIntOrNull() ?: 0))
                "property" -> {
                    val e = elems.lastOrNull() ?: continue
                    if (p.getOrNull(1) == "list" && p.size >= 5) e.props.add(Prop(p[4], p[2], true, p[3]))
                    else if (p.size >= 3) e.props.add(Prop(p[2], p[1]))
                }
            }
        }
        val binary = format == "binary_little_endian"
        if (!binary && format != "ascii") return null
        val names = elems.flatMap { e -> e.props.map { it.name } }
        val vertex = elems.firstOrNull { it.name == "vertex" } ?: return null
        val px = vertex.props.indexOfFirst { it.name == "x" }
        val py = vertex.props.indexOfFirst { it.name == "y" }
        val pz = vertex.props.indexOfFirst { it.name == "z" }
        if (px < 0 || py < 0 || pz < 0 || names.isEmpty()) return null
        val cr = vertex.props.indexOfFirst { it.name == "red" }
        val cg = vertex.props.indexOfFirst { it.name == "green" }
        val cb = vertex.props.indexOfFirst { it.name == "blue" }
        val hasColour = cr >= 0 && cg >= 0 && cb >= 0
        val pos = Growable()
        val color = Ints()
        val tris = Ints()
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        var off = start
        val text = if (binary) null else String(b, start, b.size - start, Charsets.UTF_8).lineSequence().filter { it.isNotBlank() }.iterator()
        for (e in elems) {
            if (!binary) {
                val lines = text ?: return null
                repeat(e.count) {
                    if (!lines.hasNext()) return null
                    val v = lines.next().trim().split(WS)
                    if (e.name == "vertex") {
                        pos.add(f(v[px])); pos.add(f(v[py])); pos.add(f(v[pz]))
                        color.add(if (hasColour) colourOf(v[cr], v[cg], v[cb]) else 0)
                    } else if (e.name == "face") {
                        val k = v[0].toIntOrNull() ?: return null
                        for (j in 1 until k - 1) { tris.add(v[1].toInt()); tris.add(v[j + 1].toInt()); tris.add(v[j + 2].toInt()) }
                    }
                }
            } else {
                when (e.name) {
                    "vertex" -> repeat(e.count) {
                        val vals = DoubleArray(e.props.size)
                        for ((i, pr) in e.props.withIndex()) {
                            if (pr.isList) {
                                val c = readNum(bb, off, pr.type).toInt(); off += sizeOf(pr.type)
                                off += c * sizeOf(pr.itemType)
                            } else {
                                vals[i] = readNum(bb, off, pr.type); off += sizeOf(pr.type)
                            }
                        }
                        pos.add(vals[px].toFloat()); pos.add(vals[py].toFloat()); pos.add(vals[pz].toFloat())
                        color.add(if (hasColour) colourOf(vals[cr].toInt(), vals[cg].toInt(), vals[cb].toInt()) else 0)
                    }
                    "face" -> repeat(e.count) {
                        for (pr in e.props) {
                            if (pr.isList) {
                                val c = readNum(bb, off, pr.type).toInt(); off += sizeOf(pr.type)
                                val idx = IntArray(c) { j -> readNum(bb, off + j * sizeOf(pr.itemType), pr.itemType).toInt() }
                                off += c * sizeOf(pr.itemType)
                                if (pr.name == "vertex_indices" || pr.name == "vertex_index") {
                                    for (j in 1 until c - 1) { tris.add(idx[0]); tris.add(idx[j]); tris.add(idx[j + 1]) }
                                }
                            } else off += sizeOf(pr.type)
                        }
                    }
                    else -> return null
                }
            }
        }
        return Raw(pos.toArray(), tris.toArray(), null, if (hasColour) color.toArray() else null, null, null, false)
    }

    private fun colourOf(r: String, g: String, b: String): Int = colourOf(r.toInt(), g.toInt(), b.toInt())

    private fun colourOf(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)

    private fun sizeOf(type: String): Int = when (type) {
        "char", "uchar", "int8", "uint8" -> 1
        "short", "ushort", "int16", "uint16" -> 2
        "double", "float64" -> 8
        else -> 4
    }

    private fun readNum(bb: ByteBuffer, at: Int, type: String): Double = when (type) {
        "char", "int8" -> bb.get(at).toDouble()
        "uchar", "uint8" -> (bb.get(at).toInt() and 0xFF).toDouble()
        "short", "int16" -> bb.getShort(at).toDouble()
        "ushort", "uint16" -> (bb.getShort(at).toInt() and 0xFFFF).toDouble()
        "int", "int32" -> bb.getInt(at).toDouble()
        "uint", "uint32" -> (bb.getInt(at).toLong() and 0xFFFFFFFFL).toDouble()
        "float", "float32" -> bb.getFloat(at).toDouble()
        "double", "float64" -> bb.getDouble(at)
        else -> 0.0
    }

    // ---- glTF / GLB -----------------------------------------------------------------------------------------

    private fun gltf(b: ByteArray, files: Map<String, ByteArray>): Raw? {
        var json = ""
        var bin: ByteArray? = null
        if (b.size >= 12 && b[0] == 'g'.code.toByte() && b[1] == 'l'.code.toByte() && b[2] == 'T'.code.toByte() && b[3] == 'F'.code.toByte()) {
            val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
            var at = 12
            while (at + 8 <= b.size) {
                val len = bb.getInt(at)
                val type = bb.getInt(at + 4)
                if (len < 0 || at + 8 + len > b.size) return null
                val data = b.copyOfRange(at + 8, at + 8 + len)
                if (type == 0x4E4F534A) json = String(data, Charsets.UTF_8)
                else if (type == 0x004E4942) bin = data
                at += 8 + len
            }
        } else {
            json = String(b, Charsets.UTF_8)
        }
        val root = Json(json).parse() as? JMap ?: return null
        val buffers: List<ByteArray?> = list(root, "buffers").map { buf ->
            val uri = (buf as? JMap)?.get("uri") as? String
            if (uri == null) bin else dataOf(uri, files)
        }
        val views = list(root, "bufferViews").map { v ->
            val m = v as? JMap ?: return null
            View(num(m["buffer"]), m["byteOffset"]?.let { num(it) } ?: 0, num(m["byteLength"]), m["byteStride"]?.let { num(it) })
        }
        val accessors = list(root, "accessors").map { a ->
            val m = a as? JMap ?: return null
            Acc(
                num(m["bufferView"]), m["byteOffset"]?.let { num(it) } ?: 0, num(m["componentType"]),
                num(m["count"]), (m["type"] as? String) ?: "SCALAR"
            )
        }
        val images: List<ByteArray?> = list(root, "images").map { im ->
            val m = im as? JMap
            val uri = m?.get("uri") as? String
            when {
                uri != null -> dataOf(uri, files)
                m?.get("bufferView") != null -> viewBytes(views, buffers, num(m["bufferView"]))
                else -> null
            }
        }
        val textures = list(root, "textures").map { t -> num((t as? JMap)?.get("source")) }
        val materials = list(root, "materials").map { mt ->
            val pbr = (mt as? JMap)?.get("pbrMetallicRoughness") as? JMap
            val factor = (pbr?.get("baseColorFactor") as? List<*>)?.map { (it as? Number)?.toFloat() ?: 1f }
            val tex = (pbr?.get("baseColorTexture") as? JMap)?.get("index")?.let { num(it) } ?: -1
            Pair(factor?.takeIf { it.size >= 3 }?.let { rgb(it[0], it[1], it[2]) }, tex)
        }
        val pos = Growable()
        val uv = Growable()
        val tris = Ints()
        var colour: Int? = null
        var image: ByteArray? = null
        var base = 0
        for (mesh in list(root, "meshes")) {
            for (prim in list(mesh as? JMap, "primitives")) {
                val pm = prim as? JMap ?: continue
                val mode = pm["mode"]?.let { num(it) } ?: 4
                if (mode != 4) continue
                val attrs = pm["attributes"] as? JMap ?: continue
                val p = accessors.getOrNull(num(attrs["POSITION"]))?.let { readAcc(it, views, buffers, 3) } ?: continue
                val count = p.size / 3
                for (v in 0 until count) {
                    pos.add(p[v * 3]); pos.add(p[v * 3 + 1]); pos.add(p[v * 3 + 2])
                }
                val t = accessors.getOrNull(num(attrs["TEXCOORD_0"]))?.let { readAcc(it, views, buffers, 2) }
                for (v in 0 until count) {
                    uv.add(t?.getOrNull(v * 2) ?: 0f)
                    uv.add(t?.getOrNull(v * 2 + 1) ?: 0f)
                }
                val idx = accessors.getOrNull(num(pm["indices"]))?.let { readAcc(it, views, buffers, 1) }
                if (idx != null) {
                    for (k in 0 until idx.size / 3) for (j in 0..2) tris.add(base + idx[k * 3 + j].toInt())
                } else {
                    for (k in 0 until count / 3) for (j in 0..2) tris.add(base + k * 3 + j)
                }
                val (factor, tex) = materials.getOrNull(num(pm["material"])) ?: Pair(null, -1)
                if (image == null && tex >= 0) image = images.getOrNull(textures.getOrNull(tex) ?: -1)
                if (colour == null) colour = factor
                base += count
            }
        }
        if (pos.n == 0 || tris.n == 0) return null
        return Raw(
            pos.toArray(), tris.toArray(),
            if (image != null && uv.n > 0) uv.toArray() else null,
            null, if (image == null) colour else null, image, false
        )
    }

    private class View(val buffer: Int, val offset: Int, val length: Int, val stride: Int?)
    private class Acc(val view: Int, val offset: Int, val component: Int, val count: Int, val type: String)

    private fun list(m: JMap?, key: String): List<Any?> = (m?.get(key) as? List<*>)?.toList() ?: emptyList()

    private fun num(v: Any?): Int = (v as? Number)?.toInt() ?: -1

    private fun viewBytes(views: List<View>, buffers: List<ByteArray?>, index: Int): ByteArray? {
        val v = views.getOrNull(index) ?: return null
        val buf = buffers.getOrNull(v.buffer) ?: return null
        if (v.offset < 0 || v.offset + v.length > buf.size) return null
        return buf.copyOfRange(v.offset, v.offset + v.length)
    }

    /** A data: link (base64) or a file that was picked along with the model. */
    private fun dataOf(uri: String, files: Map<String, ByteArray>): ByteArray? {
        if (uri.startsWith("data:")) {
            val comma = uri.indexOf(',')
            if (comma < 0) return null
            return runCatching { java.util.Base64.getDecoder().decode(uri.substring(comma + 1)) }.getOrNull()
        }
        return files[baseName(uri)]
    }

    private fun componentSize(ct: Int): Int = when (ct) {
        5120, 5121 -> 1
        5122, 5123 -> 2
        else -> 4
    }

    private fun componentCount(type: String): Int = when (type) {
        "VEC2" -> 2
        "VEC3" -> 3
        "VEC4" -> 4
        "MAT4" -> 16
        else -> 1
    }

    /** Reads an accessor into floats, [comps] per element. Integer data is scaled to 0..1 only where the view says so. */
    private fun readAcc(a: Acc, views: List<View>, buffers: List<ByteArray?>, comps: Int): FloatArray? {
        if (a.view < 0 || a.count <= 0 || a.count > MAX_POINTS * 16) return null
        val v = views.getOrNull(a.view) ?: return null
        val buf = buffers.getOrNull(v.buffer) ?: return null
        val size = componentSize(a.component)
        val have = componentCount(a.type)
        val stride = v.stride ?: (have * size)
        val bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)
        val base = v.offset + a.offset
        val out = FloatArray(a.count * comps)
        for (i in 0 until a.count) for (c in 0 until minOf(comps, have)) {
            val at = base + i * stride + c * size
            if (at < 0 || at + size > buf.size) return null
            out[i * comps + c] = when (a.component) {
                5126 -> bb.getFloat(at)
                5125 -> (bb.getInt(at).toLong() and 0xFFFFFFFFL).toFloat()
                5123 -> (bb.getShort(at).toInt() and 0xFFFF).toFloat()
                5121 -> (buf[at].toInt() and 0xFF).toFloat()
                else -> return null
            }
        }
        return out
    }

    private fun f(s: String): Float = s.toFloatOrNull() ?: 0f

    private val WS = Regex("\\s+")

    // ---- JSON (the small part of the standard that glTF uses) ------------------------------------------------

    private class Json(private val s: String) {
        private var i = 0

        fun parse(): Any? = value()

        private fun ws() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        private fun value(): Any? {
            ws()
            if (i >= s.length) return null
            return when (s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> { i += 4; true }
                'f' -> { i += 5; false }
                'n' -> { i += 4; null }
                else -> num()
            }
        }

        private fun obj(): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>()
            i++
            ws()
            if (i < s.length && s[i] == '}') { i++; return m }
            while (i < s.length) {
                ws()
                val k = str()
                ws(); i++ // the colon
                m[k] = value()
                ws()
                if (i < s.length && s[i] == ',') { i++; continue }
                i++ // the closing brace
                break
            }
            return m
        }

        private fun arr(): List<Any?> {
            val l = ArrayList<Any?>()
            i++
            ws()
            if (i < s.length && s[i] == ']') { i++; return l }
            while (i < s.length) {
                l.add(value())
                ws()
                if (i < s.length && s[i] == ',') { i++; continue }
                i++
                break
            }
            return l
        }

        private fun str(): String {
            val sb = StringBuilder()
            i++
            while (i < s.length && s[i] != '"') {
                if (s[i] == '\\' && i + 1 < s.length) {
                    i++
                    when (s[i]) {
                        'n' -> sb.append('\n')
                        't' -> sb.append('\t')
                        'u' -> { sb.append(s.substring(i + 1, i + 5).toInt(16).toChar()); i += 4 }
                        else -> sb.append(s[i])
                    }
                } else sb.append(s[i])
                i++
            }
            i++
            return sb.toString()
        }

        private fun num(): Double {
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
            return s.substring(start, i).toDoubleOrNull() ?: 0.0
        }
    }
}
