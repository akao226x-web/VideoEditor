package com.example.videoeditor

import android.app.AlertDialog
import android.content.ContentValues
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The CGI studio: a 3D workspace kept apart from the video editor.
 * The viewport is a small software renderer (flat shading, painter's order), so it runs on weak phones.
 * Keyframes, playback and undo work on the scene; nothing here touches the video editor.
 */
class CgiActivity : AppCompatActivity() {

    private companion object {
        const val PI_F = 3.1415927f
        const val GIZMO = 1.3f
        val BG = 0xFF07050B.toInt()
        val PANEL = 0xFF140D1F.toInt()
        val OVERLAY = 0xCC140D1F.toInt()
        val SURFACE = 0xFF1C1428.toInt()
        val ACCENT = 0xFFC9A6FF.toInt()
        val ACCENT_SOFT = 0x88C9A6FF.toInt()
        val VIOLET = 0xFF8E5CFF.toInt()
        val VIOLET_DARK = 0xFF5B3BA8.toInt()
        val VIOLET_SOFT = 0x338E5CFF.toInt()
        val RED = 0xFFFF3B5C.toInt()
        val DIM = 0xFF6F6785.toInt()
        val GRID = 0x40C9A6FF
        val TICK = 0x553C3050
        val DARK_SWATCH = 0xFF2A2433.toInt()
        val PALETTE = listOf(VIOLET, ACCENT, RED, Color.WHITE, DARK_SWATCH)
        val AXIS = listOf(RED, VIOLET, Color.WHITE)
        val FPS_STEPS = listOf(24, 30, 60)
        val DURATION_STEPS = listOf(2, 5, 10, 20)
    }

    // ---- maths -------------------------------------------------------------------------------

    private data class Vec(val x: Float, val y: Float, val z: Float) {
        operator fun plus(o: Vec) = Vec(x + o.x, y + o.y, z + o.z)
        operator fun minus(o: Vec) = Vec(x - o.x, y - o.y, z - o.z)
        operator fun times(k: Float) = Vec(x * k, y * k, z * k)
        fun dot(o: Vec): Float = x * o.x + y * o.y + z * o.z
        fun cross(o: Vec) = Vec(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
        fun norm(): Vec {
            val l = sqrt(dot(this))
            return if (l < 1e-6f) this else this * (1f / l)
        }
        fun at(a: Int): Float = when (a) {
            0 -> x
            1 -> y
            else -> z
        }
        fun setAt(a: Int, v: Float): Vec = when (a) {
            0 -> copy(x = v)
            1 -> copy(y = v)
            else -> copy(z = v)
        }
        fun mix(o: Vec, t: Float): Vec = this + (o - this) * t
        fun floorAt(m: Float) = Vec(max(m, x), max(m, y), max(m, z))

        companion object {
            val ZERO = Vec(0f, 0f, 0f)
            val ONE = Vec(1f, 1f, 1f)
        }
    }

    /** A position, Euler rotation in degrees, and scale. A camera pose is (yaw, pitch, distance) and a target. */
    private data class Pose(val pos: Vec, val rot: Vec, val scl: Vec) {
        fun lerp(o: Pose, t: Float) = Pose(pos.mix(o.pos, t), rot.mix(o.rot, t), scl.mix(o.scl, t))

        companion object {
            /** Value at frame f: held before the first key and after the last, eased in between. */
            fun sample(keys: List<Key>, base: Pose, f: Int): Pose {
                if (keys.isEmpty()) return base
                if (f <= keys.first().frame) return keys.first().pose
                if (f >= keys.last().frame) return keys.last().pose
                for (i in 0 until keys.size - 1) {
                    val a = keys[i]
                    val b = keys[i + 1]
                    if (f in a.frame..b.frame) {
                        val t = (f - a.frame).toFloat() / max(1, b.frame - a.frame)
                        val e = t * t * (3f - 2f * t)
                        return a.pose.lerp(b.pose, e)
                    }
                }
                return keys.last().pose
            }
        }
    }

    private data class Key(val frame: Int, val pose: Pose)

    private enum class Kind { CUBE, SPHERE, PYRAMID, PLANE }

    private enum class Tool { SELECT, MOVE, ROTATE, SCALE, MATERIAL, LIGHT }

    private class Obj(
        val id: Int,
        var name: String,
        val kind: Kind,
        var color: Int,
        var base: Pose,
        var keys: List<Key>
    ) {
        var visible = true
        var locked = false
        fun pose(f: Int): Pose = Pose.sample(keys, base, f)
        fun copy(): Obj = Obj(id, name, kind, color, base, keys).also {
            it.visible = visible
            it.locked = locked
        }
    }

    /** The whole scene. Lists are replaced, never edited in place, so a copy is cheap and safe. */
    private class Scene {
        val objects = ArrayList<Obj>()
        var camBase = Pose(Vec(0.6f, 0.45f, 9f), Vec(0f, 0.5f, 0f), Vec.ONE)
        var camKeys: List<Key> = emptyList()
        var lightYaw = 0.8f
        var lightPitch = 0.9f
        var nextId = 1

        fun copy(): Scene {
            val s = Scene()
            objects.forEach { s.objects.add(it.copy()) }
            s.camBase = camBase
            s.camKeys = camKeys
            s.lightYaw = lightYaw
            s.lightPitch = lightPitch
            s.nextId = nextId
            return s
        }
    }

    private class Mesh(val verts: List<Vec>, val faces: List<IntArray>)

    /** Meshes are built the first time they are needed and then kept. */
    private object Meshes {
        private val cache = HashMap<String, Mesh>()

        fun get(kind: Kind, seg: Int): Mesh = cache.getOrPut("${kind.name}$seg") { build(kind, seg) }

        private fun build(kind: Kind, seg: Int): Mesh {
            val h = 0.5f
            return when (kind) {
                Kind.CUBE -> Mesh(
                    listOf(
                        Vec(-h, -h, -h), Vec(h, -h, -h), Vec(h, h, -h), Vec(-h, h, -h),
                        Vec(-h, -h, h), Vec(h, -h, h), Vec(h, h, h), Vec(-h, h, h)
                    ),
                    listOf(
                        intArrayOf(0, 3, 2, 1), intArrayOf(4, 5, 6, 7), intArrayOf(0, 4, 7, 3),
                        intArrayOf(1, 2, 6, 5), intArrayOf(0, 1, 5, 4), intArrayOf(3, 7, 6, 2)
                    )
                )
                Kind.PYRAMID -> Mesh(
                    listOf(Vec(-h, -h, -h), Vec(h, -h, -h), Vec(h, -h, h), Vec(-h, -h, h), Vec(0f, h, 0f)),
                    listOf(
                        intArrayOf(0, 1, 2, 3), intArrayOf(0, 1, 4), intArrayOf(1, 2, 4),
                        intArrayOf(2, 3, 4), intArrayOf(3, 0, 4)
                    )
                )
                Kind.PLANE -> Mesh(
                    listOf(Vec(-h, 0f, -h), Vec(h, 0f, -h), Vec(h, 0f, h), Vec(-h, 0f, h)),
                    listOf(intArrayOf(0, 1, 2, 3))
                )
                Kind.SPHERE -> {
                    val lat = max(3, seg * 3 / 4)
                    val verts = ArrayList<Vec>()
                    for (i in 0..lat) for (j in 0 until seg) {
                        val th = PI_F * i / lat
                        val ph = 2f * PI_F * j / seg
                        verts.add(Vec(h * sin(th) * cos(ph), h * cos(th), h * sin(th) * sin(ph)))
                    }
                    val faces = ArrayList<IntArray>()
                    for (i in 0 until lat) for (j in 0 until seg) {
                        val a = i * seg + j
                        val b = i * seg + (j + 1) % seg
                        val c = (i + 1) * seg + (j + 1) % seg
                        val d = (i + 1) * seg + j
                        faces.add(intArrayOf(a, d, c, b))
                    }
                    Mesh(verts, faces)
                }
            }
        }
    }

    private class Poly(val x: FloatArray, val y: FloatArray, val depth: Float, val color: Int, val obj: Int)

    private class Cam(
        val eye: Vec, val f: Vec, val r: Vec, val u: Vec,
        val focal: Float, val cx: Float, val cy: Float
    ) {
        fun depth(p: Vec): Float = (p - eye).dot(f)

        fun project(p: Vec): PointF? {
            val d = p - eye
            val z = d.dot(f)
            if (z < 0.05f) return null
            return PointF(cx + focal * d.dot(r) / z, cy - focal * d.dot(u) / z)
        }
    }

    // ---- state -------------------------------------------------------------------------------

    private var scene = Scene()
    private val undo = ArrayList<Scene>()
    private val redo = ArrayList<Scene>()
    private var pendingSnap = false
    private var frameNo = 0
    private var fps = 30
    private var durSec = 5
    private val total: Int get() = fps * durSec
    /** -1 nothing, -2 camera, otherwise the object id. */
    private var selId = -1
    private var tool = Tool.SELECT
    private var playing = false
    private var loop = true
    private var lowQuality = false
    private var showGrid = true
    private var wire = false
    private var timelineH = -1

    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            if (!playing) return
            frameNo++
            if (frameNo > total) {
                if (loop) frameNo = 0 else {
                    frameNo = total
                    pause()
                    return
                }
            }
            refresh()
            handler.postDelayed(this, 1000L / fps)
        }
    }

    private lateinit var viewport: Viewport
    private lateinit var timeline: Timeline
    private lateinit var timelineScroll: ScrollView
    private lateinit var palette: LinearLayout
    private lateinit var frameLabel: TextView
    private lateinit var playBtn: ImageView
    private lateinit var keyBtn: ImageView
    private lateinit var loopBtn: ImageView
    private lateinit var fpsChip: TextView
    private lateinit var durChip: TextView
    private lateinit var undoBtn: ImageView
    private lateinit var redoBtn: ImageView
    private lateinit var gridBtn: ImageView
    private lateinit var wireBtn: ImageView
    private lateinit var qualBtn: ImageView
    private val railButtons = HashMap<Tool, ImageView>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        scene.objects.add(Obj(scene.nextId++, "مکعب 1", Kind.CUBE, VIOLET, Pose(Vec(0f, 0.5f, 0f), Vec.ZERO, Vec.ONE), emptyList()))
        selId = scene.objects[0].id
        setContentView(buildUi())
        refresh()
    }

    override fun onPause() {
        super.onPause()
        pause()
        // An opened project is kept up to date when the user leaves; a new, unsaved scene is only saved by the button
        if (projectId != null) saveProject()
    }

    // ---- scene helpers ------------------------------------------------------------------------

    private fun selObj(): Obj? = scene.objects.firstOrNull { it.id == selId }

    private fun camPoseAt(f: Int): Pose = Pose.sample(scene.camKeys, scene.camBase, f)

    private fun setObjPose(o: Obj, p: Pose) {
        if (o.keys.isEmpty()) o.base = p else o.keys = upsert(o.keys, Key(frameNo, p))
    }

    private fun setCamPose(p: Pose) {
        if (scene.camKeys.isEmpty()) scene.camBase = p else scene.camKeys = upsert(scene.camKeys, Key(frameNo, p))
    }

    private fun upsert(keys: List<Key>, k: Key): List<Key> = (keys.filter { it.frame != k.frame } + k).sortedBy { it.frame }

    /** The first key also keeps the old resting pose at frame 0, so the object does not jump. */
    private fun addKey(keys: List<Key>, base: Pose, p: Pose): List<Key> {
        val start = if (keys.isEmpty() && frameNo != 0) listOf(Key(0, base)) else keys
        return upsert(start, Key(frameNo, p))
    }

    private fun selectedHasKey(): Boolean {
        val keys = if (selId == -2) scene.camKeys else (selObj()?.keys ?: emptyList())
        return keys.any { it.frame == frameNo }
    }

    private fun snap() {
        undo.add(scene.copy())
        if (undo.size > 60) undo.removeAt(0)
        redo.clear()
    }

    /** Called on the first real change of a gesture, so one gesture is one undo step. */
    private fun editStart() {
        if (pendingSnap) {
            snap()
            pendingSnap = false
        }
    }

    private fun doUndo() {
        if (undo.isEmpty()) return
        redo.add(scene.copy())
        scene = undo.removeAt(undo.size - 1)
        pause()
    }

    private fun doRedo() {
        if (redo.isEmpty()) return
        undo.add(scene.copy())
        scene = redo.removeAt(redo.size - 1)
        pause()
    }

    private fun addObject(kind: Kind) {
        snap()
        val n = scene.objects.count { it.kind == kind } + 1
        val slot = scene.objects.size % 4 - 1.5f
        val y = if (kind == Kind.PLANE) 0f else 0.5f
        val scl = if (kind == Kind.PLANE) Vec(3f, 1f, 3f) else Vec.ONE
        val o = Obj(scene.nextId++, "${kindName(kind)} $n", kind, VIOLET, Pose(Vec(slot * 1.6f, y, 0f), Vec.ZERO, scl), emptyList())
        scene.objects.add(o)
        selId = o.id
        refresh()
    }

    private fun paintSel(c: Int) {
        val o = selObj() ?: return
        if (o.locked) return
        snap()
        o.color = c
        refresh()
    }

    private fun presetCam(yaw: Float, pitch: Float) {
        snap()
        val p = camPoseAt(frameNo)
        setCamPose(p.copy(pos = Vec(yaw, pitch, p.pos.z)))
        refresh()
    }

    private fun toggleKey() {
        if (selId == -2) {
            snap()
            val exists = scene.camKeys.any { it.frame == frameNo }
            scene.camKeys = if (exists) scene.camKeys.filter { it.frame != frameNo }
            else addKey(scene.camKeys, scene.camBase, camPoseAt(frameNo))
        } else {
            val o = selObj() ?: return
            snap()
            val exists = o.keys.any { it.frame == frameNo }
            o.keys = if (exists) o.keys.filter { it.frame != frameNo } else addKey(o.keys, o.base, o.pose(frameNo))
        }
        refresh()
    }

    private fun togglePlay() {
        if (playing) {
            pause()
            return
        }
        if (frameNo >= total) frameNo = 0
        playing = true
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, 1000L / fps)
        refresh()
    }

    private fun pause() {
        playing = false
        handler.removeCallbacks(tick)
        refresh()
    }

    private fun refresh() {
        if (::viewport.isInitialized) viewport.invalidate()
        if (::timeline.isInitialized) {
            val h = (dpf(18f) + (scene.objects.size + 1) * dpf(28f)).roundToInt()
            if (h != timelineH) {
                timelineH = h
                timeline.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h)
            }
            timeline.invalidate()
        }
        if (!::frameLabel.isInitialized) return
        frameLabel.text = frameNo.toString()
        playBtn.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        loopBtn.setColorFilter(if (loop) ACCENT else DIM)
        gridBtn.setColorFilter(if (showGrid) ACCENT else DIM)
        wireBtn.setColorFilter(if (wire) ACCENT else DIM)
        qualBtn.setImageResource(if (lowQuality) R.drawable.ic_q_fast else R.drawable.ic_q_fine)
        fpsChip.text = fps.toString()
        durChip.text = durSec.toString()
        keyBtn.alpha = if (selId == -1) 0.35f else 1f
        keyBtn.background = if (selectedHasKey()) rounded(VIOLET_DARK, 12) else null
        palette.visibility = if (tool == Tool.MATERIAL) View.VISIBLE else View.GONE
        for ((t, v) in railButtons) v.background = if (t == tool) rounded(VIOLET_DARK, 12) else null
        undoBtn.alpha = if (undo.isEmpty()) 0.35f else 1f
        redoBtn.alpha = if (redo.isEmpty()) 0.35f else 1f
    }

    // ---- geometry -----------------------------------------------------------------------------

    private fun toWorld(v: Vec, p: Pose): Vec {
        val s = Vec(v.x * p.scl.x, v.y * p.scl.y, v.z * p.scl.z)
        return rotateEuler(s, p.rot) + p.pos
    }

    private fun rotateEuler(v: Vec, r: Vec): Vec {
        val ax = Math.toRadians(r.x.toDouble()).toFloat()
        val ay = Math.toRadians(r.y.toDouble()).toFloat()
        val az = Math.toRadians(r.z.toDouble()).toFloat()
        val cx = cos(ax)
        val sx = sin(ax)
        val y1 = v.y * cx - v.z * sx
        val z1 = v.y * sx + v.z * cx
        val x1 = v.x
        val cy = cos(ay)
        val sy = sin(ay)
        val x2 = x1 * cy + z1 * sy
        val z2 = -x1 * sy + z1 * cy
        val cz = cos(az)
        val sz = sin(az)
        return Vec(x2 * cz - y1 * sz, x2 * sz + y1 * cz, z2)
    }

    private fun makeCam(p: Pose, w: Float, h: Float): Cam {
        val yaw = p.pos.x
        val pitch = p.pos.y
        val dist = p.pos.z
        val eye = p.rot + Vec(cos(pitch) * sin(yaw), sin(pitch), cos(pitch) * cos(yaw)) * dist
        val f = (p.rot - eye).norm()
        val r = f.cross(Vec(0f, 1f, 0f)).norm()
        val u = r.cross(f)
        return Cam(eye, f, r, u, min(w, h) * 1.1f, w / 2f, h / 2f)
    }

    private fun lightDir(): Vec = Vec(
        cos(scene.lightPitch) * sin(scene.lightYaw),
        sin(scene.lightPitch),
        cos(scene.lightPitch) * cos(scene.lightYaw)
    ).norm()

    private fun axisVec(i: Int): Vec = when (i) {
        0 -> Vec(1f, 0f, 0f)
        1 -> Vec(0f, 1f, 0f)
        else -> Vec(0f, 0f, 1f)
    }

    private fun shade(c: Int, k: Float): Int = Color.argb(
        255,
        (Color.red(c) * k).toInt().coerceIn(0, 255),
        (Color.green(c) * k).toInt().coerceIn(0, 255),
        (Color.blue(c) * k).toInt().coerceIn(0, 255)
    )

    private fun polysOf(o: Obj, cam: Cam, ld: Vec): List<Poly> {
        val mesh = Meshes.get(o.kind, if (lowQuality) 8 else 16)
        val pose = o.pose(frameNo)
        val w = ArrayList<Vec>(mesh.verts.size)
        for (v in mesh.verts) w.add(toWorld(v, pose))
        val out = ArrayList<Poly>(mesh.faces.size)
        for (f in mesh.faces) {
            val xs = FloatArray(f.size)
            val ys = FloatArray(f.size)
            var ok = true
            var depth = 0f
            var cen = Vec.ZERO
            for (k in f.indices) {
                val p = w[f[k]]
                cen = cen + p
                val s = cam.project(p)
                if (s == null) {
                    ok = false
                    break
                }
                xs[k] = s.x
                ys[k] = s.y
                depth += cam.depth(p)
            }
            if (!ok) continue
            cen = cen * (1f / f.size)
            var n = (w[f[1]] - w[f[0]]).cross(w[f[2]] - w[f[0]]).norm()
            if (n.dot(cam.eye - cen) < 0f) n = n * -1f
            val lam = max(0f, n.dot(ld))
            out.add(Poly(xs, ys, depth / f.size, shade(o.color, 0.38f + 0.62f * lam), o.id))
        }
        return out
    }

    private fun inside(p: Poly, x: Float, y: Float): Boolean {
        var pos = false
        var neg = false
        val n = p.x.size
        for (i in 0 until n) {
            val j = (i + 1) % n
            val cr = (p.x[j] - p.x[i]) * (y - p.y[i]) - (p.y[j] - p.y[i]) * (x - p.x[i])
            if (cr > 0f) pos = true else if (cr < 0f) neg = true
            if (pos && neg) return false
        }
        return true
    }

    private fun distToSeg(px: Float, py: Float, a: PointF, b: PointF): Float {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val len2 = dx * dx + dy * dy
        val t = if (len2 < 1e-3f) 0f else ((px - a.x) * dx + (py - a.y) * dy) / len2
        val tc = t.coerceIn(0f, 1f)
        val ex = a.x + dx * tc - px
        val ey = a.y + dy * tc - py
        return sqrt(ex * ex + ey * ey)
    }

    private fun span2(e: MotionEvent): Float {
        val dx = e.getX(0) - e.getX(1)
        val dy = e.getY(0) - e.getY(1)
        return sqrt(dx * dx + dy * dy)
    }

    private fun kindIcon(k: Kind): Int = when (k) {
        Kind.CUBE -> R.drawable.ic_cgi_cube
        Kind.SPHERE -> R.drawable.ic_cgi_sphere
        Kind.PYRAMID -> R.drawable.ic_cgi_pyramid
        Kind.PLANE -> R.drawable.ic_cgi_plane
    }

    private fun kindName(k: Kind): String = when (k) {
        Kind.CUBE -> "مکعب"
        Kind.SPHERE -> "کره"
        Kind.PYRAMID -> "هرم"
        Kind.PLANE -> "صفحه"
    }

    private fun diamond(cx: Float, cy: Float, r: Float): Path = Path().apply {
        moveTo(cx, cy - r)
        lineTo(cx + r, cy)
        lineTo(cx, cy + r)
        lineTo(cx - r, cy)
        close()
    }

    private fun drawIcon(cv: Canvas, res: Int, cx: Float, cy: Float, size: Float, color: Int) {
        val d = getDrawable(res)?.mutate() ?: return
        val half = size / 2f
        d.setBounds((cx - half).roundToInt(), (cy - half).roundToInt(), (cx + half).roundToInt(), (cy + half).roundToInt())
        d.setTint(color)
        d.draw(cv)
    }

    // ---- viewport -----------------------------------------------------------------------------

    private inner class Viewport(c: Context) : View(c) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        private var twoFinger = false
        private var moved = false
        private var grab = -1
        private var lastX = 0f
        private var lastY = 0f
        private var startX = 0f
        private var startY = 0f
        private var startT = 0L
        private var pinchD = 0f
        private var pinchX = 0f
        private var pinchY = 0f

        fun camNow(): Cam = makeCam(camPoseAt(frameNo), width.toFloat(), height.toFloat())

        override fun onDraw(cv: Canvas) {
            cv.drawColor(BG)
            val cam = camNow()
            val ld = lightDir()
            if (showGrid) drawGrid(cv, cam)
            drawAxes(cv, cam, ld)
            val polys = ArrayList<Poly>()
            for (o in scene.objects) if (o.visible) polys.addAll(polysOf(o, cam, ld))
            polys.sortByDescending { it.depth }
            for (p in polys) drawPoly(cv, p)
            drawGizmo(cv, cam)
        }

        private fun drawGrid(cv: Canvas, cam: Cam) {
            for (i in -6..6) {
                val k = i.toFloat()
                line(cv, cam, Vec(k, 0f, -6f), Vec(k, 0f, 6f), GRID, dpf(1f))
                line(cv, cam, Vec(-6f, 0f, k), Vec(6f, 0f, k), GRID, dpf(1f))
            }
        }

        private fun drawAxes(cv: Canvas, cam: Cam, ld: Vec) {
            for (i in 0..2) line(cv, cam, Vec.ZERO, axisVec(i) * 3f, AXIS[i], dpf(2f))
            if (tool == Tool.LIGHT) {
                val tip = ld * 3f
                line(cv, cam, Vec.ZERO, tip, Color.WHITE, dpf(1.5f))
                cam.project(tip)?.let { drawDot(cv, it, dpf(6f), Color.WHITE) }
            }
        }

        private fun drawGizmo(cv: Canvas, cam: Cam) {
            if (tool != Tool.MOVE) return
            val o = selObj() ?: return
            val base = o.pose(frameNo).pos
            for (i in 0..2) {
                val tip = base + axisVec(i) * GIZMO
                line(cv, cam, base, tip, AXIS[i], dpf(3f))
                cam.project(tip)?.let { drawDot(cv, it, dpf(5f), AXIS[i]) }
            }
        }

        private fun line(cv: Canvas, cam: Cam, a: Vec, b: Vec, color: Int, w: Float) {
            val p = cam.project(a) ?: return
            val q = cam.project(b) ?: return
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = w
            paint.color = color
            cv.drawLine(p.x, p.y, q.x, q.y, paint)
        }

        private fun drawDot(cv: Canvas, p: PointF, r: Float, color: Int) {
            paint.style = Paint.Style.FILL
            paint.color = color
            cv.drawCircle(p.x, p.y, r, paint)
        }

        private fun drawPoly(cv: Canvas, p: Poly) {
            path.rewind()
            path.moveTo(p.x[0], p.y[0])
            for (i in 1 until p.x.size) path.lineTo(p.x[i], p.y[i])
            path.close()
            if (!wire) {
                paint.style = Paint.Style.FILL
                paint.color = p.color
                cv.drawPath(path, paint)
            }
            val sel = p.obj == selId
            if (wire || sel || !lowQuality) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = if (sel) dpf(2.2f) else dpf(1f)
                paint.color = when {
                    sel -> ACCENT
                    wire -> p.color
                    else -> shade(p.color, 0.55f)
                }
                cv.drawPath(path, paint)
            }
        }

        private fun gizmoHit(x: Float, y: Float): Int {
            if (tool != Tool.MOVE) return -1
            val o = selObj() ?: return -1
            val cam = camNow()
            val base = o.pose(frameNo).pos
            val p0 = cam.project(base) ?: return -1
            for (i in 0..2) {
                val p1 = cam.project(base + axisVec(i) * GIZMO) ?: continue
                if (distToSeg(x, y, p0, p1) < dpf(24f)) return i
            }
            return -1
        }

        private fun pick(x: Float, y: Float): Int {
            val cam = camNow()
            val ld = lightDir()
            var best = -1
            var bestD = Float.MAX_VALUE
            for (o in scene.objects) {
                if (!o.visible) continue
                for (p in polysOf(o, cam, ld)) {
                    if (p.depth < bestD && inside(p, x, y)) {
                        bestD = p.depth
                        best = o.id
                    }
                }
            }
            return best
        }

        private fun tapAt(x: Float, y: Float) {
            val id = pick(x, y)
            selId = if (id != -1) id else if (selId == -2) -2 else -1
            refresh()
        }

        private fun orbit(dx: Float, dy: Float) {
            val p = camPoseAt(frameNo)
            val pitch = (p.pos.y + dy * 0.006f).coerceIn(-1.45f, 1.45f)
            setCamPose(p.copy(pos = Vec(p.pos.x - dx * 0.008f, pitch, p.pos.z)))
        }

        private fun zoomBy(ratio: Float) {
            editStart()
            val p = camPoseAt(frameNo)
            setCamPose(p.copy(pos = p.pos.copy(z = (p.pos.z * ratio).coerceIn(2f, 40f))))
        }

        private fun panBy(dx: Float, dy: Float) {
            editStart()
            val p = camPoseAt(frameNo)
            val cam = makeCam(p, width.toFloat(), height.toFloat())
            val k = p.pos.z / cam.focal
            setCamPose(p.copy(rot = p.rot - cam.r * (dx * k) + cam.u * (dy * k)))
        }

        private fun moveAlong(axis: Int, dx: Float, dy: Float) {
            val o = selObj() ?: return
            if (o.locked) return
            val cur = o.pose(frameNo)
            val cam = camNow()
            val a = axisVec(axis)
            val p0 = cam.project(cur.pos) ?: return
            val p1 = cam.project(cur.pos + a) ?: return
            val sx = p1.x - p0.x
            val sy = p1.y - p0.y
            val len2 = sx * sx + sy * sy
            if (len2 < 1f) return
            val units = (dx * sx + dy * sy) / len2
            setObjPose(o, cur.copy(pos = cur.pos + a * units))
        }

        private fun rotateSel(dx: Float, dy: Float) {
            val o = selObj() ?: return
            if (o.locked) return
            val cur = o.pose(frameNo)
            setObjPose(o, cur.copy(rot = Vec(cur.rot.x + dy * 0.6f, cur.rot.y + dx * 0.6f, cur.rot.z)))
        }

        private fun scaleSel(dy: Float) {
            val o = selObj() ?: return
            if (o.locked) return
            val cur = o.pose(frameNo)
            setObjPose(o, cur.copy(scl = (cur.scl * exp(-dy * 0.005f)).floorAt(0.05f)))
        }

        private fun dragBy(dx: Float, dy: Float) {
            editStart()
            val hasSel = selObj() != null
            when {
                grab >= 0 -> moveAlong(grab, dx, dy)
                tool == Tool.ROTATE && hasSel -> rotateSel(dx, dy)
                tool == Tool.SCALE && hasSel -> scaleSel(dy)
                tool == Tool.LIGHT -> {
                    scene.lightYaw += dx * 0.01f
                    scene.lightPitch = (scene.lightPitch + dy * 0.01f).coerceIn(0.1f, 1.45f)
                }
                else -> orbit(dx, dy)
            }
            refresh()
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastX = e.x
                    lastY = e.y
                    startX = e.x
                    startY = e.y
                    startT = e.eventTime
                    moved = false
                    twoFinger = false
                    pendingSnap = true
                    grab = gizmoHit(e.x, e.y)
                }
                MotionEvent.ACTION_POINTER_DOWN -> if (e.pointerCount == 2) {
                    twoFinger = true
                    moved = true
                    grab = -1
                    pinchD = span2(e)
                    pinchX = (e.getX(0) + e.getX(1)) / 2f
                    pinchY = (e.getY(0) + e.getY(1)) / 2f
                }
                MotionEvent.ACTION_MOVE -> {
                    if (twoFinger && e.pointerCount >= 2) {
                        val d = span2(e)
                        if (d > 1f && pinchD > 1f) zoomBy(pinchD / d)
                        pinchD = d
                        val mx = (e.getX(0) + e.getX(1)) / 2f
                        val my = (e.getY(0) + e.getY(1)) / 2f
                        panBy(mx - pinchX, my - pinchY)
                        pinchX = mx
                        pinchY = my
                    } else {
                        val dx = e.x - lastX
                        val dy = e.y - lastY
                        lastX = e.x
                        lastY = e.y
                        if (!moved && (abs(e.x - startX) > dpf(8f) || abs(e.y - startY) > dpf(8f))) moved = true
                        if (moved) dragBy(dx, dy)
                    }
                }
                MotionEvent.ACTION_POINTER_UP -> if (e.pointerCount == 2) {
                    twoFinger = false
                    moved = true
                    val keep = if (e.actionIndex == 0) 1 else 0
                    lastX = e.getX(keep)
                    lastY = e.getY(keep)
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved && !twoFinger && e.eventTime - startT < 350L) tapAt(e.x, e.y)
                    grab = -1
                }
                MotionEvent.ACTION_CANCEL -> grab = -1
            }
            invalidate()
            return true
        }
    }

    // ---- timeline -----------------------------------------------------------------------------

    private inner class Timeline(c: Context) : View(c) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private fun labelW(): Float = dpf(40f)
        private fun rulerH(): Float = dpf(18f)
        private fun rowH(): Float = dpf(28f)
        private fun span(): Float = width - labelW() - dpf(8f)

        fun rowCount(): Int = scene.objects.size + 1

        private fun targetOf(row: Int): Int = if (row == 0) -2 else scene.objects[row - 1].id

        private fun keysOf(target: Int): List<Key> =
            if (target == -2) scene.camKeys
            else (scene.objects.firstOrNull { it.id == target }?.keys ?: emptyList())

        private fun xOf(f: Int): Float = labelW() + span() * f / total.toFloat()

        private fun frameAt(x: Float): Int = ((x - labelW()) / span() * total).roundToInt().coerceIn(0, total)

        override fun onDraw(cv: Canvas) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dpf(1f)
            paint.color = TICK
            for (s in 0..durSec) {
                val x = xOf(s * fps)
                cv.drawLine(x, rulerH() - dpf(7f), x, rulerH(), paint)
            }
            for (row in 0 until rowCount()) {
                val top = rulerH() + row * rowH()
                val target = targetOf(row)
                val isSel = target == selId
                if (isSel) {
                    paint.style = Paint.Style.FILL
                    paint.color = VIOLET_SOFT
                    cv.drawRect(0f, top, width.toFloat(), top + rowH(), paint)
                }
                val icon = if (target == -2) R.drawable.ic_camera else kindIcon(scene.objects[row - 1].kind)
                drawIcon(cv, icon, labelW() / 2f, top + rowH() / 2f, dpf(16f), if (isSel) ACCENT else DIM)
                val keys = keysOf(target)
                val cy = top + rowH() / 2f
                if (keys.size > 1) {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = dpf(1.5f)
                    paint.color = ACCENT_SOFT
                    cv.drawLine(xOf(keys.first().frame), cy, xOf(keys.last().frame), cy, paint)
                }
                for (k in keys) {
                    paint.style = Paint.Style.FILL
                    paint.color = if (k.frame == frameNo) Color.WHITE else ACCENT
                    cv.drawPath(diamond(xOf(k.frame), cy, dpf(4.5f)), paint)
                }
            }
            val px = xOf(frameNo)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dpf(1.5f)
            paint.color = RED
            cv.drawLine(px, 0f, px, height.toFloat(), paint)
            paint.style = Paint.Style.FILL
            cv.drawCircle(px, dpf(5f), dpf(4f), paint)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_MOVE) {
                if (e.y < rulerH()) {
                    frameNo = frameAt(e.x)
                    refresh()
                    return true
                }
                if (e.actionMasked == MotionEvent.ACTION_MOVE) return true
                val row = ((e.y - rulerH()) / rowH()).toInt()
                if (row !in 0 until rowCount()) return true
                val target = targetOf(row)
                val cy = rulerH() + row * rowH() + rowH() / 2f
                val hit = keysOf(target).firstOrNull {
                    abs(xOf(it.frame) - e.x) < dpf(10f) && abs(cy - e.y) < dpf(12f)
                }
                if (hit != null) frameNo = hit.frame
                selId = target
                refresh()
            }
            return true
        }
    }

    // ---- layout -------------------------------------------------------------------------------

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    private fun dpf(v: Float): Float = v * resources.displayMetrics.density

    private fun rounded(color: Int, r: Int): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dpf(r.toFloat())
    }

    private fun iconButton(res: Int, name: String, action: () -> Unit): ImageView = ImageView(this).apply {
        setImageResource(res)
        setColorFilter(ACCENT)
        scaleType = ImageView.ScaleType.FIT_CENTER
        setPadding(dp(9), dp(9), dp(9), dp(9))
        contentDescription = name
        tooltipText = name
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        setOnClickListener { action() }
    }

    private fun chip(onClick: () -> Unit): TextView = TextView(this).apply {
        textSize = 12f
        setTextColor(ACCENT)
        gravity = Gravity.CENTER
        background = rounded(SURFACE, 10)
        setPadding(dp(8), dp(4), dp(8), dp(4))
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { marginStart = dp(4) }
    }

    private fun styleDialog(d: AlertDialog) {
        d.window?.setBackgroundDrawable(rounded(SURFACE, 16))
    }

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }

        val top = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(4), dp(6), dp(4))
        }
        top.addView(iconButton(R.drawable.ic_chevron, "برگشت") { finish() }.apply { rotation = 180f })
        undoBtn = iconButton(R.drawable.ic_undo, "برگشت تغییر") { doUndo(); refresh() }
        redoBtn = iconButton(R.drawable.ic_redo, "انجام دوباره") { doRedo(); refresh() }
        top.addView(undoBtn)
        top.addView(redoBtn)
        top.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        top.addView(iconButton(R.drawable.ic_save, "ذخیره پروژه") { saveProject() })
        top.addView(iconButton(R.drawable.ic_download, "بازکردن پروژه") { showOpenProjects() })
        top.addView(iconButton(R.drawable.ic_export, "خروجی تصویر") { exportPng() })
        top.addView(iconButton(R.drawable.ic_cgi_hierarchy, "سلسله‌مراتب") { showHierarchy() })
        top.addView(iconButton(R.drawable.ic_settings, "ویژگی‌ها") { showProps() })
        root.addView(top, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)))

        val middle = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        middle.addView(buildRail(), LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.MATCH_PARENT))

        viewport = Viewport(this)
        val stage = FrameLayout(this)
        stage.addView(viewport, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        stage.addView(
            buildViewOverlay(),
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START)
                .apply { setMargins(dp(6), dp(6), dp(6), dp(6)) }
        )
        stage.addView(
            buildDisplayOverlay(),
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END)
                .apply { setMargins(dp(6), dp(6), dp(6), dp(6)) }
        )
        middle.addView(stage, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        root.addView(middle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(PANEL)
        }
        palette = buildPalette()
        bottom.addView(palette, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)))
        bottom.addView(buildTimelineHeader(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)))
        timeline = Timeline(this)
        timelineScroll = ScrollView(this).apply {
            addView(timeline, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        bottom.addView(timelineScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(124)))
        root.addView(bottom, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return root
    }

    private fun buildRail(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(PANEL)
            setPadding(0, dp(6), 0, dp(6))
        }
        val items = listOf(
            Triple(R.drawable.ic_cgi_select, "انتخاب", Tool.SELECT),
            Triple(R.drawable.ic_cgi_move, "جابه‌جایی", Tool.MOVE),
            Triple(R.drawable.ic_rotate, "چرخش", Tool.ROTATE),
            Triple(R.drawable.ic_cgi_scale, "مقیاس", Tool.SCALE),
            Triple(R.drawable.ic_cgi_material, "متریال", Tool.MATERIAL),
            Triple(R.drawable.ic_cgi_light, "نور", Tool.LIGHT)
        )
        for ((res, name, t) in items) {
            val btn = iconButton(res, name) { tool = t; refresh() }
            railButtons[t] = btn
            col.addView(btn)
        }
        col.addView(iconButton(R.drawable.ic_cgi_cube, "افزودن شیء") { showAdd() })
        return col
    }

    private fun buildViewOverlay(): View {
        val row = LinearLayout(this).apply {
            background = rounded(OVERLAY, 14)
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }
        row.addView(iconButton(R.drawable.ic_cgi_view_persp, "پرسپکتیو") { presetCam(0.6f, 0.45f) })
        row.addView(iconButton(R.drawable.ic_cgi_view_top, "نمای بالا") { presetCam(0f, 1.45f) })
        row.addView(iconButton(R.drawable.ic_cgi_view_front, "نمای جلو") { presetCam(0f, 0f) })
        row.addView(iconButton(R.drawable.ic_cgi_view_side, "نمای کنار") { presetCam(1.5708f, 0f) })
        return row
    }

    private fun buildDisplayOverlay(): View {
        val row = LinearLayout(this).apply {
            background = rounded(OVERLAY, 14)
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }
        gridBtn = iconButton(R.drawable.ic_cgi_grid, "شبکه") { showGrid = !showGrid; refresh() }
        wireBtn = iconButton(R.drawable.ic_cgi_wire, "سیم‌کشی") { wire = !wire; refresh() }
        qualBtn = iconButton(R.drawable.ic_q_fine, "کیفیت پیش‌نمایش") { lowQuality = !lowQuality; refresh() }
        row.addView(gridBtn)
        row.addView(wireBtn)
        row.addView(qualBtn)
        return row
    }

    private fun buildPalette(): LinearLayout {
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            setBackgroundColor(PANEL)
            visibility = View.GONE
        }
        for (c in PALETTE) {
            val sw = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(c)
                    setStroke(dp(1), 0x66FFFFFF)
                }
                setOnClickListener { paintSel(c) }
            }
            row.addView(sw, LinearLayout.LayoutParams(dp(26), dp(26)).apply { setMargins(dp(5), 0, dp(5), 0) })
        }
        return row
    }

    private fun buildTimelineHeader(): View {
        val h = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(8), 0)
        }
        keyBtn = iconButton(R.drawable.ic_key, "کلیدفریم") { toggleKey(); refresh() }
        loopBtn = iconButton(R.drawable.ic_cgi_loop, "تکرار") { loop = !loop; refresh() }
        fpsChip = chip {
            fps = FPS_STEPS[(FPS_STEPS.indexOf(fps) + 1) % FPS_STEPS.size]
            frameNo = frameNo.coerceAtMost(total)
            refresh()
        }
        fpsChip.contentDescription = "فریم بر ثانیه"
        durChip = chip {
            durSec = DURATION_STEPS[(DURATION_STEPS.indexOf(durSec) + 1) % DURATION_STEPS.size]
            frameNo = frameNo.coerceAtMost(total)
            refresh()
        }
        durChip.contentDescription = "مدت انیمیشن (ثانیه)"
        h.addView(keyBtn)
        h.addView(loopBtn)
        h.addView(fpsChip)
        h.addView(durChip)
        h.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        frameLabel = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.WHITE)
            setPadding(dp(6), 0, dp(6), 0)
        }
        h.addView(frameLabel)
        playBtn = iconButton(R.drawable.ic_play, "پخش") { togglePlay() }.apply {
            background = rounded(VIOLET, 22)
            setColorFilter(Color.WHITE)
        }
        h.addView(playBtn)
        return h
    }

    // ---- dialogs ------------------------------------------------------------------------------

    private fun propRange(kind: Int): Pair<Float, Float> = when (kind) {
        0 -> Pair(-5f, 5f)
        1 -> Pair(-180f, 180f)
        else -> Pair(0.1f, 4f)
    }

    private fun propValue(p: Pose, kind: Int, axis: Int): Float = when (kind) {
        0 -> p.pos.at(axis)
        1 -> p.rot.at(axis)
        else -> p.scl.at(axis)
    }

    private fun applyProp(p: Pose, kind: Int, axis: Int, v: Float): Pose = when (kind) {
        0 -> p.copy(pos = p.pos.setAt(axis, v))
        1 -> p.copy(rot = p.rot.setAt(axis, v))
        else -> p.copy(scl = p.scl.setAt(axis, v))
    }

    private fun slider(color: Int, value: Float, kind: Int, axis: Int, id: Int): SeekBar {
        val (lo, hi) = propRange(kind)
        return SeekBar(this).apply {
            max = 1000
            progress = ((value - lo) / (hi - lo) * 1000f).roundToInt().coerceIn(0, 1000)
            progressTintList = ColorStateList.valueOf(color)
            thumbTintList = ColorStateList.valueOf(color)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val o = scene.objects.firstOrNull { it.id == id } ?: return
                    val v = lo + (hi - lo) * p / 1000f
                    editStart()
                    setObjPose(o, applyProp(o.pose(frameNo), kind, axis, v))
                    refresh()
                }

                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        }
    }

    private fun showProps() {
        val first = selObj() ?: return
        val id = first.id
        pendingSnap = true
        val cur = first.pose(frameNo)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val groups = listOf(Pair(R.drawable.ic_cgi_move, 0), Pair(R.drawable.ic_rotate, 1), Pair(R.drawable.ic_cgi_scale, 2))
        for ((icon, kind) in groups) {
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            row.addView(
                ImageView(this).apply {
                    setImageResource(icon)
                    setColorFilter(ACCENT)
                },
                LinearLayout.LayoutParams(dp(26), dp(26))
            )
            for (axis in 0..2) {
                row.addView(
                    slider(AXIS[axis], propValue(cur, kind, axis), kind, axis, id),
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) }
                )
            }
            col.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        }
        AlertDialog.Builder(this).setView(col).create().also { styleDialog(it) }.show()
    }

    private fun showAdd() {
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        val dlg = AlertDialog.Builder(this).setView(row).create()
        styleDialog(dlg)
        for (k in Kind.values()) {
            row.addView(
                iconButton(kindIcon(k), kindName(k)) {
                    addObject(k)
                    dlg.dismiss()
                },
                LinearLayout.LayoutParams(dp(56), dp(56))
            )
        }
        dlg.show()
    }

    private fun hierRow(icon: Int, title: String, sel: Boolean, pick: () -> Unit): LinearLayout = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = rounded(if (sel) VIOLET_DARK else 0, 12)
        setPadding(dp(8), dp(4), dp(4), dp(4))
        setOnClickListener { pick() }
        addView(
            ImageView(this@CgiActivity).apply {
                setImageResource(icon)
                setColorFilter(ACCENT)
            },
            LinearLayout.LayoutParams(dp(24), dp(24))
        )
        addView(
            TextView(this@CgiActivity).apply {
                text = title
                setTextColor(Color.WHITE)
                textSize = 14f
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) }
        )
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { bottomMargin = dp(4) }
    }

    private fun rowIcon(res: Int, action: () -> Unit): ImageView = ImageView(this).apply {
        setImageResource(res)
        setColorFilter(ACCENT)
        setPadding(dp(6), dp(6), dp(6), dp(6))
        layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
        setOnClickListener { action() }
    }

    // ---- saving, opening, exporting, duplicating ------------------------------------------

    private var projectId: String? = null
    private var projectTitle = "پروژه سه‌بعدی"

    private fun projectsDir(): java.io.File = java.io.File(filesDir, "cgi").apply { mkdirs() }

    /** Writes a temporary file first and then renames it, so a failed save never leaves a half-written project. */
    private fun saveProject() {
        val id = projectId ?: ("p" + System.currentTimeMillis()).also { projectId = it }
        val target = java.io.File(projectsDir(), "$id.json")
        val temp = java.io.File(projectsDir(), "$id.json.tmp")
        try {
            temp.writeText(sceneJson(scene, projectTitle).toString())
            if (!temp.renameTo(target)) {
                target.delete()
                check(temp.renameTo(target)) { "rename failed" }
            }
        } catch (e: Exception) {
            temp.delete()
            Notice.show(this, "پروژه ذخیره نشد: ${e.message ?: "خطای نامشخص"}", Notice.Kind.ERROR)
        }
    }

    private fun showOpenProjects() {
        val files = projectsDir().listFiles { f -> f.name.endsWith(".json") }
            ?.sortedByDescending { it.lastModified() } ?: emptyList()
        if (files.isEmpty()) {
            Notice.show(this, "هنوز پروژه‌ای ذخیره نشده است", Notice.Kind.WARNING)
            return
        }
        val names = files.map { f ->
            runCatching { JSONObject(f.readText()).optString("title", f.nameWithoutExtension) }
                .getOrDefault(f.nameWithoutExtension)
        }.toTypedArray()
        val dlg = AlertDialog.Builder(this).setTitle("بازکردن پروژه").setItems(names) { _, i ->
            openProject(files[i])
        }.create()
        styleDialog(dlg)
        dlg.show()
    }

    private fun openProject(file: java.io.File) {
        pause()
        val parsed = try {
            parseProject(file.readText())
        } catch (e: Exception) {
            // The file is left as it is, so a damaged project can be recovered by hand
            Notice.show(this, "این پروژه خوانده نشد؛ فایل دست‌نخورده ماند", Notice.Kind.ERROR)
            return
        }
        snap()
        scene = parsed.first
        projectTitle = parsed.second
        projectId = file.nameWithoutExtension
        selId = -1
        refresh()
    }

    /** Saves the frame as it looks now, at full quality, into Pictures/Creative. */
    private fun exportPng() {
        if (viewport.width <= 0 || viewport.height <= 0) return
        val wasLow = lowQuality
        lowQuality = false
        val bitmap = try {
            Bitmap.createBitmap(viewport.width, viewport.height, Bitmap.Config.ARGB_8888).also { viewport.draw(Canvas(it)) }
        } catch (e: Exception) {
            Notice.show(this, "تصویر ساخته نشد: ${e.message ?: "خطای نامشخص"}", Notice.Kind.ERROR)
            return
        } finally {
            lowQuality = wasLow
        }
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "Creative_CGI_${System.currentTimeMillis()}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Creative")
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        val wrote = uri != null && runCatching {
            contentResolver.openOutputStream(uri)?.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } ?: false
        }.getOrDefault(false)
        bitmap.recycle()
        if (wrote && uri != null) {
            Notice.show(this, "تصویر در Pictures/Creative ذخیره شد", Notice.Kind.SUCCESS)
        } else {
            uri?.let { contentResolver.delete(it, null, null) }
            Notice.show(this, "تصویر ذخیره نشد", Notice.Kind.ERROR)
        }
    }

    /** A copy of the object, moved a little to the right; keyframes move with it. */
    private fun duplicate(o: Obj) {
        snap()
        val offset = Vec(0.8f, 0f, 0f)
        val copy = Obj(
            scene.nextId++,
            "${o.name} کپی",
            o.kind,
            o.color,
            o.base.copy(pos = o.base.pos + offset),
            o.keys.map { Key(it.frame, it.pose.copy(pos = it.pose.pos + offset)) }
        )
        copy.visible = o.visible
        copy.locked = false
        scene.objects.add(copy)
        selId = copy.id
    }

    private fun sceneJson(s: Scene, title: String): JSONObject = JSONObject()
        .put("version", 1)
        .put("title", title)
        .put("objects", JSONArray().apply {
            for (o in s.objects) put(
                JSONObject()
                    .put("id", o.id)
                    .put("name", o.name)
                    .put("kind", o.kind.name)
                    .put("color", o.color)
                    .put("base", poseJson(o.base))
                    .put("keys", keysJson(o.keys))
                    .put("visible", o.visible)
                    .put("locked", o.locked)
            )
        })
        .put("camBase", poseJson(s.camBase))
        .put("camKeys", keysJson(s.camKeys))
        .put("lightYaw", s.lightYaw.toDouble())
        .put("lightPitch", s.lightPitch.toDouble())
        .put("nextId", s.nextId)

    private fun keysJson(keys: List<Key>): JSONArray = JSONArray().apply {
        for (k in keys) put(JSONObject().put("frame", k.frame).put("pose", poseJson(k.pose)))
    }

    private fun vecJson(v: Vec): JSONArray = JSONArray().put(v.x.toDouble()).put(v.y.toDouble()).put(v.z.toDouble())

    private fun poseJson(p: Pose): JSONObject = JSONObject()
        .put("pos", vecJson(p.pos)).put("rot", vecJson(p.rot)).put("scl", vecJson(p.scl))

    private fun vecFrom(a: JSONArray): Vec = Vec(a.getDouble(0).toFloat(), a.getDouble(1).toFloat(), a.getDouble(2).toFloat())

    private fun poseFrom(o: JSONObject): Pose =
        Pose(vecFrom(o.getJSONArray("pos")), vecFrom(o.getJSONArray("rot")), vecFrom(o.getJSONArray("scl")))

    private fun keysFrom(a: JSONArray): List<Key> = (0 until a.length()).map { i ->
        val o = a.getJSONObject(i)
        Key(o.getInt("frame"), poseFrom(o.getJSONObject("pose")))
    }

    /** Throws when the text is not a project, so the caller can keep the file untouched. */
    private fun parseProject(text: String): Pair<Scene, String> {
        val j = JSONObject(text)
        val s = Scene()
        val objs = j.getJSONArray("objects")
        for (i in 0 until objs.length()) {
            val o = objs.getJSONObject(i)
            val obj = Obj(
                o.getInt("id"),
                o.getString("name"),
                Kind.valueOf(o.getString("kind")),
                o.getInt("color"),
                poseFrom(o.getJSONObject("base")),
                keysFrom(o.getJSONArray("keys"))
            )
            obj.visible = o.optBoolean("visible", true)
            obj.locked = o.optBoolean("locked", false)
            s.objects.add(obj)
        }
        s.camBase = poseFrom(j.getJSONObject("camBase"))
        s.camKeys = keysFrom(j.getJSONArray("camKeys"))
        s.lightYaw = j.getDouble("lightYaw").toFloat()
        s.lightPitch = j.getDouble("lightPitch").toFloat()
        // A new object must never reuse an id that is already in the file
        s.nextId = maxOf(j.getInt("nextId"), (s.objects.maxOfOrNull { it.id } ?: 0) + 1)
        return s to j.optString("title", "پروژه سه‌بعدی")
    }

    private fun showHierarchy() {
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        val scroll = ScrollView(this).apply { addView(list) }
        val dlg = AlertDialog.Builder(this).setView(scroll).create()
        styleDialog(dlg)
        fun rebuild() {
            list.removeAllViews()
            list.addView(hierRow(R.drawable.ic_camera, "دوربین", selId == -2) {
                selId = -2
                refresh()
                dlg.dismiss()
            })
            for (o in scene.objects) {
                val row = hierRow(kindIcon(o.kind), o.name, selId == o.id) {
                    selId = o.id
                    refresh()
                    dlg.dismiss()
                }
                row.addView(rowIcon(if (o.visible) R.drawable.ic_eye else R.drawable.ic_eye_off) {
                    o.visible = !o.visible
                    refresh()
                    rebuild()
                })
                row.addView(rowIcon(if (o.locked) R.drawable.ic_lock else R.drawable.ic_unlock) {
                    o.locked = !o.locked
                    refresh()
                    rebuild()
                })
                row.addView(rowIcon(R.drawable.ic_copy) {
                    duplicate(o)
                    refresh()
                    rebuild()
                })
                row.addView(rowIcon(R.drawable.ic_delete) {
                    snap()
                    scene.objects.remove(o)
                    if (selId == o.id) selId = -1
                    refresh()
                    rebuild()
                })
                list.addView(row)
            }
        }
        rebuild()
        dlg.show()
    }
}
