package com.example.videoeditor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

private enum class Drag { NONE, ORBIT, OBJECT, FREE, SCULPT, PAINT, LIGHT, ENVIRON }

/**
 * The 3D view. One finger orbits or moves the selected object (with the tool), two fingers zoom and pan.
 * The picture that will be exported sits inside the view with its own frame; the rest is dimmed.
 */
internal class CgiViewport(private val host: CgiActivity) : View(host) {
    /** Space at the bottom that the toolbar covers. */
    var bottomInset = 0f

    private val pipeline = CgiPipeline()
    private val frame = CgiFrame()
    private val drawer = CgiDrawer(resources.displayMetrics.density)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val whole = RectF()
    private val shotRect = RectF()
    private var cam: CgiCamera? = null
    private val slop = dp(8f)
    /** Half-size picture used while the scene plays or is dragged; it is stretched to the full view. */
    private var small: Bitmap? = null
    private var smallCanvas: Canvas? = null
    private val smallPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    init {
        CgiSurface.warm()
    }

    private var drag = Drag.NONE
    private var grab = -1
    private var target: CgiObj? = null
    private var center = CgiVec.ZERO
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var downT = 0L
    private var lastTapT = 0L
    private var pinchA = 0f
    private var lastTapX = 0f
    private var lastTapY = 0f
    private var moved = false
    private var pinch = false
    private var pinchD = 0f
    private var pinchX = 0f
    private var pinchY = 0f
    private var touchX = -1f
    private var touchY = -1f
    /** The last world point the brush touched in this stroke, so a fast drag paints the whole way. */
    private var lastHit: CgiVec? = null

    /** The camera pose that is shown: the free look when one is open, otherwise the render camera. */
    fun cameraPose(): CgiPose = host.freeView ?: host.scene.camPose(host.frameNo.toFloat())

    private fun dp(v: Float) = v * resources.displayMetrics.density

    private fun layoutShot() {
        whole.set(0f, 0f, width.toFloat(), height.toFloat())
        val margin = dp(4f)
        val areaW = width - 2 * margin
        val areaH = height - bottomInset - 2 * margin
        val ratio = host.scene.render.ratio
        var w = areaW
        var h = areaW / ratio
        if (h > areaH) {
            h = areaH
            w = areaH * ratio
        }
        val cx = width / 2f
        val cy = margin + areaH / 2f
        shotRect.set(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
    }

    // How long a picture takes, averaged over recent frames; the high setting drops to low when it gets slow
    private var frameMs = 16f
    private var autoLow = false

    override fun onDraw(cv: Canvas) {
        val started = System.nanoTime()
        val s = host.scene
        if (width <= 0 || height <= 0) return
        layoutShot()
        val pose = cameraPose()
        val c = CgiCamera(pose, s.fov, shotRect.centerX(), shotRect.centerY(), shotRect.width(), shotRect.height())
        cam = c
        val t = host.frameNo.toFloat()
        val low = host.quality <= 1 || (host.quality == 2 && autoLow)
        pipeline.build(s, t, c, low, frame, ghosts(), coarseFar = true)
        if (busy() && width >= 240) {
            drawSmall(cv, s, pose, c)
        } else {
            cv.drawColor(Color.BLACK)
            drawer.draw(cv, s, frame, whole, whole, pose.pos.x, host.wire, afterFloor = helpers(c))
        }
        overlays(cv, c, t)
        // Only the picture on screen changes; the project and the saved video keep their quality
        val took = (System.nanoTime() - started) / 1_000_000f
        frameMs += (took - frameMs) * 0.1f
        if (host.quality == 2) {
            if (!autoLow && frameMs > 45f) autoLow = true
            else if (autoLow && frameMs < 25f) autoLow = false
        }
    }

    /**
     * Playback and the low quality setting are drawn at half size and stretched, to keep them smooth. Touching never changes the picture:
     * the same frame, at the same size, is shown while a finger is down, moves or lifts.
     */
    private fun busy(): Boolean = host.playing || host.quality == 0

    private fun drawSmall(cv: Canvas, s: CgiScene, pose: CgiPose, c: CgiCamera) {
        // The buffer size and the scale are taken from the same numbers, so the picture lines up pixel for pixel
        val w = (width * FAST).toInt().coerceAtLeast(1)
        val h = (height * FAST).toInt().coerceAtLeast(1)
        val sx = w / width.toFloat()
        val sy = h / height.toFloat()
        var buf = small
        if (buf == null || buf.width != w || buf.height != h) {
            buf?.recycle()
            buf = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            small = buf
            smallCanvas = Canvas(buf)
        }
        val inner = smallCanvas ?: return
        inner.drawColor(Color.BLACK)
        inner.save()
        inner.scale(sx, sy)
        drawer.draw(inner, s, frame, whole, whole, pose.pos.x, host.wire, sx, sy, helpers(c))
        inner.restore()
        cv.drawBitmap(buf, null, whole, smallPaint)
    }

    /** What is drawn between the ground and the objects: the grid, when it is on. */
    private fun helpers(c: CgiCamera): ((Canvas) -> Unit)? =
        { canvas: Canvas -> grid(canvas, c) }.takeIf { host.showGrid }

    private fun ghosts(): List<CgiGhost> {
        if (!host.onion) return emptyList()
        val o = host.selected() ?: return emptyList()
        if (!o.kind.hasMesh) return emptyList()
        val step = host.onionStep
        val f = host.frameNo
        val out = ArrayList<CgiGhost>(2)
        if (f - step >= 0) out.add(CgiGhost(o.id, (f - step).toFloat(), CgiTheme.VIOLET, 0.28f))
        if (f + step <= host.scene.totalFrames) out.add(CgiGhost(o.id, (f + step).toFloat(), CgiTheme.RED, 0.28f))
        return out
    }

    private fun line(cv: Canvas, c: CgiCamera, a: CgiVec, b: CgiVec, color: Int, width: Float) {
        val p = c.project(a) ?: return
        val q = c.project(b) ?: return
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = width
        paint.color = color
        cv.drawLine(p[0], p[1], q[0], q[1], paint)
    }

    private fun dot(cv: Canvas, p: FloatArray, r: Float, color: Int) {
        paint.style = Paint.Style.FILL
        paint.color = color
        cv.drawCircle(p[0], p[1], r, paint)
    }

    /** The floor grid: the editable space, [GRID_HALF] units to each side of the middle. */
    private fun grid(cv: Canvas, c: CgiCamera) {
        val half = GRID_HALF.toInt()
        for (i in -half..half) {
            val k = i.toFloat()
            gridLine(cv, c, CgiVec(k, 0f, -GRID_HALF), CgiVec(k, 0f, GRID_HALF))
            gridLine(cv, c, CgiVec(-GRID_HALF, 0f, k), CgiVec(GRID_HALF, 0f, k))
        }
    }

    /**
     * One grid line. A dark edge is drawn under the purple line so it shows on a bright day too.
     * Lines fade with distance from the camera, which gives the floor depth. Parts behind the camera are cut off.
     */
    private fun gridLine(cv: Canvas, c: CgiCamera, from: CgiVec, to: CgiVec) {
        val da = c.depth(from)
        val db = c.depth(to)
        if (da < NEAR_CUT && db < NEAR_CUT) return
        val cut = if (da < NEAR_CUT || db < NEAR_CUT) (NEAR_CUT - da) / (db - da) else 0f
        val a = if (da < NEAR_CUT) from + (to - from) * cut else from
        val b = if (db < NEAR_CUT) from + (to - from) * cut else to
        val mx = (a.x + b.x) * 0.5f - c.eye.x
        val mz = (a.z + b.z) * 0.5f - c.eye.z
        val fade = (1f - kotlin.math.sqrt(mx * mx + mz * mz) / FADE_DISTANCE).coerceIn(0.12f, 1f)
        line(cv, c, a, b, withAlpha(0xFF000000.toInt(), 0.6f * fade), dp(2.5f))
        line(cv, c, a, b, withAlpha(CgiTheme.GRID, fade * 2.5f), dp(1f))
    }

    private fun withAlpha(colour: Int, k: Float): Int {
        val a = ((colour ushr 24) * k).toInt().coerceIn(0, 255)
        return (colour and 0x00FFFFFF) or (a shl 24)
    }

    /** Where the end of axis [axis] (0 x, 1 y, 2 z) of the small indicator is, for sign +1 or -1. */
    private fun axisEnd(c: CgiCamera, axis: Int, sign: Int, out: FloatArray) {
        val a = CgiVec.axis(axis) * sign.toFloat()
        out[0] = width - dp(40f) + a.dot(c.r) * dp(20f)
        out[1] = dp(40f) - a.dot(c.u) * dp(20f)
    }

    /** The axis indicator in the top-right corner: its ends show the directions of the world axes on screen. */
    private fun axes(cv: Canvas, c: CgiCamera) {
        val cx = width - dp(40f)
        val cy = dp(40f)
        val p = FloatArray(2)
        for (axis in 0..2) {
            val colour = AXIS_COLOURS[axis]
            axisEnd(c, axis, 1, p)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(2f)
            paint.color = colour
            cv.drawLine(cx, cy, p[0], p[1], paint)
            paint.style = Paint.Style.FILL
            cv.drawCircle(p[0], p[1], dp(4.5f), paint)
            axisEnd(c, axis, -1, p)
            paint.style = Paint.Style.STROKE
            cv.drawCircle(p[0], p[1], dp(3.5f), paint)
        }
        paint.style = Paint.Style.FILL
    }

    /** A tap on an end of the indicator turns the camera to look from that side. Returns false when nothing was hit. */
    private fun viewAt(x: Float, y: Float, c: CgiCamera): Boolean {
        if (x < width - dp(90f) || y > dp(90f)) return false
        val p = FloatArray(2)
        for (axis in 0..2) for (sign in intArrayOf(1, -1)) {
            axisEnd(c, axis, sign, p)
            val dx = x - p[0]
            val dy = y - p[1]
            if (kotlin.math.sqrt(dx * dx + dy * dy) > dp(18f)) continue
            // Yaw and pitch of the camera for each side: the eye sits on the side that was tapped
            val pose = cameraPose()
            val (yaw, pitch) = when (axis) {
                0 -> (if (sign > 0) PI_HALF else -PI_HALF) to 0f
                1 -> 0f to (if (sign > 0) 1.45f else -1.45f)
                else -> (if (sign > 0) 0f else Math.PI.toFloat()) to 0f
            }
            glideTo(pose.copy(pos = CgiVec(yaw, pitch, pose.pos.z)))
            return true
        }
        return false
    }

    private fun overlays(cv: Canvas, c: CgiCamera, t: Float) {
        axes(cv, c)
        val s = host.scene
        val o = host.selected()
        if (host.motionPath && o != null && o.kind.hasMesh) {
            val step = maxOf(1, s.fps / 6)
            var prev: FloatArray? = null
            var f = 0
            while (f <= s.totalFrames) {
                val p = c.project(s.world(o, f.toFloat()).point(CgiVec.ZERO))
                if (p != null && prev != null) {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = dp(1.6f)
                    paint.color = CgiTheme.ACCENT
                    cv.drawLine(prev[0], prev[1], p[0], p[1], paint)
                }
                prev = p
                f += step
            }
            for (k in o.keys) {
                c.project(s.world(o, k.frame.toFloat()).point(CgiVec.ZERO))?.let { dot(cv, it, dp(3f), CgiTheme.ACCENT) }
            }
        }
        if (o != null && o.kind != CgiKind.SMOKE) {
            val corners = CgiGeom.boxCorners(s, o, t)
            if (corners.size == 8) {
                val edges = arrayOf(0 to 1, 1 to 2, 2 to 3, 3 to 0, 4 to 5, 5 to 6, 6 to 7, 7 to 4, 0 to 4, 1 to 5, 2 to 6, 3 to 7)
                for ((a, b) in edges) line(cv, c, corners[a], corners[b], CgiTheme.ACCENT, dp(1.2f))
            }
        }
        // Lamps: the sun is a disc, and a line with arrows shows where its light goes; a point light is a dot in its colour
        for (lamp in s.objects) {
            if (!lamp.kind.lamp || !s.shown(lamp)) continue
            val p = s.world(lamp, t).point(CgiVec.ZERO)
            if (lamp.kind == CgiKind.LIGHT) {
                c.project(p)?.let { dot(cv, it, dp(5f), lamp.material.color) }
                continue
            }
            val len = kotlin.math.max(0.001f, p.length())
            val back = p * (-1f / len)
            val end = back * (len + 2f)
            val mid = (p + end) * 0.5f
            val side = CgiVec(-back.z, 0f, back.x) * 0.3f
            line(cv, c, p, end, CgiTheme.TEXT, dp(1.5f))
            line(cv, c, mid, mid - back * 0.5f + side, CgiTheme.TEXT, dp(1.5f))
            line(cv, c, mid, mid - back * 0.5f - side, CgiTheme.TEXT, dp(1.5f))
            c.project(p)?.let { dot(cv, it, dp(9f), s.sunColor) }
        }
        if (o != null && host.tool == CgiTool.MOVE && !s.lockedDeep(o)) {
            val base = s.world(o, t).point(CgiVec.ZERO)
            val colors = intArrayOf(CgiTheme.RED, CgiTheme.ACCENT, CgiTheme.TEXT)
            for (i in 0..2) {
                val tip = base + CgiVec.axis(i) * GIZMO
                line(cv, c, base, tip, colors[i], dp(3f))
                c.project(tip)?.let { dot(cv, it, dp(5f), colors[i]) }
            }
        }
        if ((host.tool == CgiTool.SCULPT || host.tool == CgiTool.PAINT) && touchX >= 0f) {
            val r = dp(14f) + host.brushSize * dp(60f)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(4f)
            paint.color = 0x88000000.toInt()
            cv.drawCircle(touchX, touchY, r, paint)
            paint.strokeWidth = dp(2f)
            paint.color = if (host.tool == CgiTool.PAINT) host.paintColor else CgiTheme.TEXT
            cv.drawCircle(touchX, touchY, r, paint)
        }
    }

    // ---- camera -----------------------------------------------------------------------------

    // A smooth move of the camera to a new view; a touch stops it
    private var glideFrom: CgiPose? = null
    private var glideTo: CgiPose? = null
    private var glideStart = 0L
    private var glideWasFree = false
    private val glideStep = Runnable { stepGlide() }

    /** Moves the camera to [target] over a short time instead of jumping. */
    private fun glideTo(target: CgiPose) {
        stopGlide()
        val from = cameraPose()
        glideFrom = from
        glideTo = target
        glideStart = System.nanoTime()
        glideWasFree = host.freeView != null
        host.freeView = from
        postOnAnimation(glideStep)
    }

    private fun stepGlide() {
        val from = glideFrom ?: return
        val to = glideTo ?: return
        val t = ((System.nanoTime() - glideStart) / 1_000_000f / GLIDE_MS).coerceIn(0f, 1f)
        val e = t * t * (3f - 2f * t)
        if (t < 1f) {
            host.freeView = from.lerp(to, e)
            host.dirty = true
            invalidate()
            postOnAnimation(glideStep)
        } else {
            stopGlide()
            applyCamera(to)
        }
    }

    /** Ends a glide where it is; a stale callback that comes later finds nothing to do. */
    private fun stopGlide() {
        if (glideFrom == null) return
        glideFrom = null
        glideTo = null
        if (!glideWasFree) host.freeView = null
    }

    private fun applyCamera(p: CgiPose) {
        val free = host.freeView
        if (free != null) {
            host.freeView = p
        } else {
            host.gestureChange()
            CgiEdit.setCamPose(host.scene, host.frameNo, p)
        }
        host.dirty = true
    }

    private fun orbit(dx: Float, dy: Float) {
        val p = cameraPose()
        val pitch = (p.pos.y + dy * 0.006f).coerceIn(-1.45f, 1.45f)
        applyCamera(p.copy(pos = CgiVec(p.pos.x - dx * 0.008f, pitch, p.pos.z)))
    }

    private fun zoom(ratio: Float) {
        val p = cameraPose()
        applyCamera(p.copy(pos = p.pos.copy(z = (p.pos.z * ratio).coerceIn(2f, 40f))))
    }

    private fun pan(dx: Float, dy: Float) {
        val c = cam ?: return
        val p = cameraPose()
        val k = p.pos.z / c.focal
        applyCamera(p.copy(rot = p.rot - c.r * (dx * k) + c.u * (dy * k)))
    }

    // ---- objects ----------------------------------------------------------------------------

    private fun gizmoHit(x: Float, y: Float, o: CgiObj, c: CgiCamera): Int {
        val base = host.scene.world(o, host.frameNo.toFloat()).point(CgiVec.ZERO)
        val p0 = c.project(base) ?: return -1
        for (i in 0..2) {
            val p1 = c.project(base + CgiVec.axis(i) * GIZMO) ?: continue
            if (distToSeg(x, y, p0, p1) < dp(24f)) return i
        }
        return -1
    }

    private fun distToSeg(px: Float, py: Float, a: FloatArray, b: FloatArray): Float {
        val dx = b[0] - a[0]
        val dy = b[1] - a[1]
        val len2 = dx * dx + dy * dy
        val t = if (len2 < 1e-3f) 0f else (((px - a[0]) * dx + (py - a[1]) * dy) / len2).coerceIn(0f, 1f)
        val ex = a[0] + dx * t - px
        val ey = a[1] + dy * t - py
        return kotlin.math.sqrt(ex * ex + ey * ey)
    }

    private fun moveAlong(o: CgiObj, axis: Int, dx: Float, dy: Float, c: CgiCamera) {
        val f = host.frameNo
        val cur = o.pose(f)
        val a = CgiVec.axis(axis)
        val p0 = c.project(cur.pos) ?: return
        val p1 = c.project(cur.pos + a) ?: return
        val sx = p1[0] - p0[0]
        val sy = p1[1] - p0[1]
        val len2 = sx * sx + sy * sy
        if (len2 < 1f) return
        val units = (dx * sx + dy * sy) / len2
        host.gestureChange()
        CgiEdit.setPose(o, f, cur.copy(pos = cur.pos + a * units))
    }

    private fun changeObject(o: CgiObj, transform: (CgiPose) -> CgiPose) {
        val f = host.frameNo
        host.gestureChange()
        CgiEdit.setPose(o, f, transform(o.pose(f)))
    }

    private fun sculptStep(o: CgiObj, dx: Float, dy: Float, c: CgiCamera) {
        val x = host.scene.world(o, host.frameNo.toFloat())
        val k = (center - c.eye).dot(c.f) / c.focal
        val drag = c.r * (dx * k) - c.u * (dy * k)
        val radius = CgiBrush.worldRadius(o, o.pose(host.frameNo), host.brushSize)
        val strength = host.brushStrength * 0.2f
        if (host.brushMode == CgiSculpt.GRAB) center += drag
        CgiBrush.sculpt(o, x, center, radius, strength, host.brushMode, drag)
    }

    // ---- touch ------------------------------------------------------------------------------

    /** The stroke the environment brush is making now. */
    private var env: CgiEnvStroke? = null

    /** How far from the eye the brush last hit something. */
    private var envDepth = 6f

    /** Adds a copy where the touch lands: on the nearest object's surface, or on the ground. */
    private fun envTouch(x: Float, y: Float, c: CgiCamera) {
        val stroke = env ?: return
        val s = host.scene
        val f = host.frameNo.toFloat()
        val ray = c.ray(x, y)
        var bestT = Float.MAX_VALUE
        var bestP: CgiVec? = null
        var bestN = CgiVec(0f, 1f, 0f)
        for (o in s.objects) {
            if (!o.kind.hasMesh || o.kind == CgiKind.GROUP || !s.shown(o) || s.lockedDeep(o)) continue
            val hit = CgiGeom.rayHit(s, o, f, c.eye, ray) ?: continue
            if (hit.first >= bestT) continue
            bestT = hit.first
            bestP = hit.second
            // Ground faces up; any other shape faces away from its middle
            bestN = if (o.kind == CgiKind.PLANE || o.kind == CgiKind.WATER) {
                CgiVec(0f, 1f, 0f)
            } else {
                val mid = s.world(o, f).point(CgiVec.ZERO)
                val d = hit.second - mid
                val len = kotlin.math.sqrt(d.x * d.x + d.y * d.y + d.z * d.z)
                if (len > 1e-6f) CgiVec(d.x / len, d.y / len, d.z / len) else CgiVec(0f, 1f, 0f)
            }
        }
        // The ground plane, when the ray reaches it before anything else
        if (ray.y < -1e-4f) {
            val t = -c.eye.y / ray.y
            if (t > 0f && t < bestT) {
                bestT = t
                bestP = CgiVec(c.eye.x + ray.x * t, 0f, c.eye.z + ray.z * t)
                bestN = CgiVec(0f, 1f, 0f)
            }
        }
        // Nothing is in the way, for example when the finger moves up towards the sky: the copy stays at the
        // distance of the last thing hit, and faces the camera
        if (bestP != null) envDepth = bestT
        val p = bestP ?: CgiVec(c.eye.x + ray.x * envDepth, c.eye.y + ray.y * envDepth, c.eye.z + ray.z * envDepth)
        val n = if (bestP != null) bestN else CgiVec(-ray.x, -ray.y, -ray.z)
        stroke.dab(p, n)
        host.dirty = true
        invalidate()
    }

    private fun begin(x: Float, y: Float, time: Long, c: CgiCamera) {
        downX = x; downY = y; lastX = x; lastY = y
        stopGlide()
        downT = time
        moved = false
        pinch = false
        grab = -1
        target = null
        drag = Drag.ORBIT
        if (host.playing) host.pause()
        host.beginGesture()
        // Sculpting and painting work on the piece that was touched, even inside a folder; moving uses the folder
        val o = if (host.tool == CgiTool.SCULPT || host.tool == CgiTool.PAINT) host.edited() else host.selected()
        val f = host.frameNo
        val locked = o != null && host.scene.lockedDeep(o)
        when {
            host.tool == CgiTool.ENVIRONMENT -> {
                host.snapshot()
                env = CgiEnvStroke.start(
                    host.scene, CgiEnvMode.values()[host.envMode.coerceIn(0, CgiEnvMode.values().size - 1)], host.envKind, host.envSize, host.envLabel()
                )
                drag = Drag.ENVIRON
                envTouch(x, y, c)
            }
            (host.tool == CgiTool.SCULPT || host.tool == CgiTool.PAINT) && o != null && o.kind.editable && !locked -> {
                val hit = CgiGeom.rayHit(host.scene, o, f.toFloat(), c.eye, c.ray(x, y))
                if (hit != null) {
                    host.snapshot()
                    CgiBrush.beginStroke(o, paint = host.tool == CgiTool.PAINT)
                    center = hit.second
                    target = o
                    drag = if (host.tool == CgiTool.PAINT) Drag.PAINT else Drag.SCULPT
                    touchX = x; touchY = y
                    if (host.tool == CgiTool.PAINT) {
                        lastHit = hit.second
                        CgiBrush.paint(o, host.scene.world(o, f.toFloat()), hit.second, CgiBrush.worldRadius(o, o.pose(f), host.brushSize), host.paintColor, host.brushStrength * 0.5f)
                        host.dirty = true
                        invalidate()
                    }
                }
            }
            host.tool == CgiTool.MOVE && o != null && !locked -> {
                grab = gizmoHit(x, y, o, c)
                if (grab >= 0) {
                    target = o
                    drag = Drag.OBJECT
                } else if (CgiGeom.rayHit(host.scene, o, f.toFloat(), c.eye, c.ray(x, y)) != null) {
                    // Dragging the body of the selected object moves it across the screen
                    target = o
                    drag = Drag.FREE
                }
            }
            (host.tool == CgiTool.ROTATE || host.tool == CgiTool.SCALE) && o != null && !locked -> {
                target = o
                drag = Drag.OBJECT
            }
            host.tool == CgiTool.LIGHT -> drag = Drag.LIGHT
        }
    }

    /** Paints from the last touched point to [to] in small steps, so a quick stroke leaves no gaps. */
    private fun paintTo(o: CgiObj, to: CgiVec) {
        val f = host.frameNo
        val radius = CgiBrush.worldRadius(o, o.pose(f), host.brushSize)
        val from = lastHit ?: to
        lastHit = to
        val steps = maxOf(1, ceil((to - from).length() / (radius * 0.3f)).toInt()).coerceAtMost(16)
        val x = host.scene.world(o, f.toFloat())
        for (i in 1..steps) {
            val p = from + (to - from) * (i.toFloat() / steps)
            CgiBrush.paint(o, x, p, radius, host.paintColor, host.brushStrength * 0.2f)
        }
    }

    /** Angle of the line between two fingers, in radians. */
    private fun angle(e: MotionEvent): Float =
        kotlin.math.atan2(e.getY(1) - e.getY(0), e.getX(1) - e.getX(0))

    private fun span(e: MotionEvent): Float {
        val dx = e.getX(0) - e.getX(1)
        val dy = e.getY(0) - e.getY(1)
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }

    private fun moveDrag(e: MotionEvent, c: CgiCamera) {
        if (pinch && e.pointerCount >= 2) {
            val d = span(e)
            val a = angle(e)
            val mx = (e.getX(0) + e.getX(1)) / 2f
            val my = (e.getY(0) + e.getY(1)) / 2f
            val o = target
            if (o != null && drag == Drag.OBJECT && host.tool == CgiTool.ROTATE) {
                // With the rotate tool, two fingers turn the object instead of the camera
                var turn = a - pinchA
                if (turn > kotlin.math.PI) turn -= (2 * kotlin.math.PI).toFloat()
                if (turn < -kotlin.math.PI) turn += (2 * kotlin.math.PI).toFloat()
                changeObject(o) { p -> p.copy(rot = CgiEdit.rotateAbout(p.rot, 1, Math.toDegrees(turn.toDouble()).toFloat())) }
            } else if (o != null && drag == Drag.OBJECT && host.tool == CgiTool.SCALE) {
                // With the scale tool, pinching scales the object instead of the camera
                if (d > 1f && pinchD > 1f) changeObject(o) { p -> p.copy(scl = (p.scl * (d / pinchD)).floorAt(0.05f)) }
            } else {
                if (d > 1f && pinchD > 1f) zoom(pinchD / d)
                pan(mx - pinchX, my - pinchY)
            }
            pinchD = d
            pinchA = a
            pinchX = mx
            pinchY = my
            return
        }
        val dx = e.x - lastX
        val dy = e.y - lastY
        lastX = e.x
        lastY = e.y
        if (drag == Drag.ENVIRON) {
            envTouch(e.x, e.y, c)
            return
        }
        if (drag == Drag.SCULPT || drag == Drag.PAINT) {
            touchX = e.x; touchY = e.y
            val o = target ?: return
            if (drag == Drag.SCULPT) {
                sculptStep(o, dx, dy, c)
                host.refresh()
            } else {
                val hit = CgiGeom.rayHit(host.scene, o, host.frameNo.toFloat(), c.eye, c.ray(e.x, e.y))
                if (hit != null) paintTo(o, hit.second)
                host.dirty = true
                invalidate()
            }
            return
        }
        if (!moved && (abs(e.x - downX) > slop || abs(e.y - downY) > slop)) moved = true
        if (!moved) return
        val o = target
        when (drag) {
            Drag.OBJECT -> if (o != null) {
                when {
                    grab >= 0 -> moveAlong(o, grab, dx, dy, c)
                    host.tool == CgiTool.ROTATE -> changeObject(o) { p ->
                        var r = CgiEdit.rotateAbout(p.rot, 1, dx * 0.6f)
                        r = CgiEdit.rotateAbout(r, 0, dy * 0.6f)
                        p.copy(rot = r)
                    }
                    host.tool == CgiTool.SCALE -> changeObject(o) { p ->
                        p.copy(scl = (p.scl * exp(-dy * 0.005f)).floorAt(0.05f))
                    }
                }
            }
            Drag.FREE -> if (o != null) freeMove(o, dx, dy, c)
            Drag.LIGHT -> {
                host.gestureChange()
                val sun = host.scene.sun() ?: return
                val f = host.frameNo
                val pose = sun.pose(f)
                val p = pose.pos
                val len = kotlin.math.max(0.001f, p.length())
                val yaw = kotlin.math.atan2(p.x, p.z) + dx * 0.01f
                val pitch = (kotlin.math.asin((p.y / len).coerceIn(-1f, 1f)) + dy * 0.01f).coerceIn(0.05f, 1.45f)
                val cp = kotlin.math.cos(pitch)
                val np = CgiVec(cp * kotlin.math.sin(yaw), kotlin.math.sin(pitch), cp * kotlin.math.cos(yaw)) * len
                CgiEdit.setPose(sun, f, CgiPose(np, pose.rot, pose.scl))
                host.dirty = true
            }
            else -> {
                if (drag == Drag.ORBIT && e.pointerCount == 1) orbit(dx, dy)
            }
        }
        host.refresh()
    }

    /** Moves the object across the screen, at its own distance from the camera. */
    private fun freeMove(o: CgiObj, dx: Float, dy: Float, c: CgiCamera) {
        val f = host.frameNo
        val cur = o.pose(f)
        val k = (cur.pos - c.eye).dot(c.f) / c.focal
        host.gestureChange()
        CgiEdit.setPose(o, f, cur.copy(pos = cur.pos + c.r * (dx * k) - c.u * (dy * k)))
    }

    /** A sun or point light near the tap. Those have no mesh to hit, so their dot is the target. */
    private fun lampAt(x: Float, y: Float, c: CgiCamera): Int {
        val s = host.scene
        val f = host.frameNo.toFloat()
        for (o in s.objects) {
            if (!o.kind.lamp || !s.shown(o)) continue
            val p = c.project(s.world(o, f).point(CgiVec.ZERO)) ?: continue
            if (kotlin.math.abs(p[0] - x) < dp(22f) && kotlin.math.abs(p[1] - y) < dp(22f)) return o.id
        }
        return -1
    }

    private fun tap(x: Float, y: Float, c: CgiCamera, time: Long) {
        val double = time - lastTapT < DOUBLE_TAP_MS && abs(x - lastTapX) < dp(30f) && abs(y - lastTapY) < dp(30f)
        lastTapT = if (double) 0L else time
        lastTapX = x
        lastTapY = y
        if (double) {
            doubleTap(x, y, c)
            return
        }
        val hit = CgiGeom.pick(host.scene, c, host.frameNo.toFloat(), x, y)
        val id = if (hit != -1) hit else lampAt(x, y, c)
        host.select(if (id != -1) id else if (host.selId == -2) -2 else -1)
    }

    /** Double-tap an object to frame it; double-tap empty space to return the camera to its home view. */
    private fun doubleTap(x: Float, y: Float, c: CgiCamera) {
        val hit = CgiGeom.pick(host.scene, c, host.frameNo.toFloat(), x, y)
        val id = if (hit != -1) hit else lampAt(x, y, c)
        val o = if (id != -1) host.scene.byId(id) else null
        if (o == null) {
            glideTo(HOME)
            return
        }
        val centre = host.scene.world(o, host.frameNo.toFloat()).point(CgiVec.ZERO)
        val p = cameraPose()
        glideTo(p.copy(rot = centre, pos = p.pos.copy(z = kotlin.math.min(p.pos.z, FOCUS_DISTANCE))))
    }

    private fun end() {
        // A stroke ends on its folder, or on the clay it made, which is then selected
        env?.let { host.select(it.finish()) }
        env = null
        drag = Drag.NONE
        target = null
        grab = -1
        touchX = -1f
        touchY = -1f
        lastHit = null
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val c = cam ?: return true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> begin(e.x, e.y, e.eventTime, c)
            MotionEvent.ACTION_POINTER_DOWN -> if (e.pointerCount == 2) {
                pinch = true
                moved = true
                if (drag == Drag.SCULPT || drag == Drag.PAINT || drag == Drag.ENVIRON) end()
                pinchD = span(e)
                pinchA = angle(e)
                pinchX = (e.getX(0) + e.getX(1)) / 2f
                pinchY = (e.getY(0) + e.getY(1)) / 2f
            }
            MotionEvent.ACTION_MOVE -> moveDrag(e, c)
            MotionEvent.ACTION_POINTER_UP -> if (e.pointerCount == 2) {
                pinch = false
                moved = true
                val keep = if (e.actionIndex == 0) 1 else 0
                lastX = e.getX(keep)
                lastY = e.getY(keep)
            }
            MotionEvent.ACTION_UP -> {
                val quick = !moved && !pinch && drag != Drag.SCULPT && drag != Drag.PAINT && drag != Drag.ENVIRON && e.eventTime - downT < 350L
                if (quick && !viewAt(e.x, e.y, c)) tap(e.x, e.y, c, e.eventTime)
                end()
            }
            MotionEvent.ACTION_CANCEL -> end()
        }
        invalidate()
        return true
    }

    private companion object {
        /** Half the size of the editable floor, in scene units. */
        const val GRID_HALF = 20f
        /** Distance at which the grid has faded out completely. */
        const val FADE_DISTANCE = 28f
        /** Parts of a grid line closer than this to the camera are cut off there. */
        const val NEAR_CUT = 0.2f
        const val GIZMO = 1.3f
        const val FAST = 0.5f
        const val DOUBLE_TAP_MS = 300L
        const val FOCUS_DISTANCE = 6f
        const val PI_HALF = 1.5707964f
        const val GLIDE_MS = 320f
        val AXIS_COLOURS = intArrayOf(CgiTheme.RED, Color.WHITE, CgiTheme.ACCENT)

        /** The camera's starting view, as set in a new scene. */
        val HOME = CgiPose(CgiVec(0.6f, 0.45f, 9f), CgiVec(0f, 0.5f, 0f), CgiVec.ONE)
    }
}
